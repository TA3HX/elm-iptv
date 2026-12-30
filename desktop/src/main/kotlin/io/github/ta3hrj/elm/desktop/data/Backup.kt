package io.github.ta3hrj.elm.desktop.data

import io.github.ta3hrj.elm.core.BackupLimits
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.VodOrder
import io.github.ta3hrj.elm.core.tx
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The backup needs its password before it can be restored. */
class BackupPasswordNeeded : Exception(tx("Bu yedek parolayla korunuyor.", "This backup is protected by a password."))

/**
 * Backups in the TV app's format ("elm-iptv-backup", version 2): a backup made on the TV or phone restores
 * here and the other way round. Playlists with their logins, profiles, favorites, own lists, watch later, hidden and
 * locked categories, hidden channels, guide matches, the PIN and the settings both apps have. Restoring adds
 * what is missing and never removes anything.
 */
object Backup {
    const val FORMAT = "elm-iptv-backup"

    fun build(data: AppData, now: Long = System.currentTimeMillis()): String {
        val s = data.settings
        val root = buildJsonObject {
            put("format", FORMAT)
            put("version", 2)
            put("createdAt", now)
            put("createdBy", "desktop")
            putJsonArray("playlists") {
                for (p in data.playlists) addJsonObject {
                    put("name", p.name)
                    put("type", p.type)
                    put("url", if (p.isXtream) p.server else p.url)
                    put("username", p.username.ifBlank { null })
                    put("password", p.password.ifBlank { null })
                    put("userAgent", p.userAgent?.ifBlank { null })
                    put("liveFormat", p.liveFormat)
                    put("epgUrl", p.guideUrl.ifBlank { null })
                    put("guideShiftMinutes", p.guideShiftMinutes)
                    putPersonal(data.personal(Profile.MAIN_ID), p.id)
                    putJsonArray("groupFlags") {
                        val hidden = data.hiddenGroupsOf(p.id)
                        val locked = data.lockedGroupsOf(p.id)
                        for (name in (hidden + locked).distinct()) addJsonObject {
                            put("scope", "live")
                            put("name", name)
                            put("locked", name in locked)
                            put("hidden", name in hidden)
                        }
                        for (f in data.vodFlagsOf(p.id)) addJsonObject {
                            put("scope", f.scope)
                            put("name", f.name)
                            put("locked", f.locked)
                            put("hidden", f.hidden)
                        }
                    }
                    putJsonArray("hiddenChannels") {
                        for (url in data.hiddenChannelsOf(p.id)) addJsonObject { put("streamUrl", url); put("name", "") }
                    }
                    putJsonArray("epgOverrides") {
                        for ((url, key) in data.guideLinksOf(p.id)) addJsonObject { put("streamUrl", url); put("epgKey", key) }
                    }
                    putJsonArray("profileData") {
                        for (profile in data.profiles) addJsonObject {
                            put("profile", profile.id)
                            putPersonal(data.personal(profile.id), p.id)
                        }
                    }
                }
            }
            putJsonArray("profiles") {
                for (p in listOf(Profile.MAIN) + data.profiles) addJsonObject {
                    put("id", p.id)
                    put("name", p.name)
                    put("color", p.color)
                    put("kids", p.kids)
                    // One text with a line for each category; null = every category.
                    put("allowedLive", p.allowedLive?.joinToString("\n"))
                    put("allowedMovies", p.allowedMovies?.joinToString("\n"))
                    put("allowedSeries", p.allowedSeries?.joinToString("\n"))
                }
            }
            putJsonObject("settings") {
                if (s.pinHash.isNotEmpty()) {
                    put("pin_salt", s.pinSalt)
                    put("pin_hash", s.pinHash)
                }
                put("language", when (s.language) { "tr" -> "TURKISH"; "en" -> "ENGLISH"; else -> "SYSTEM" })
                put("channel_order", when (s.channelSort) { DesktopSettings.SORT_NUMBER -> "NUMBER"; DesktopSettings.SORT_NAME -> "NAME"; else -> "PLAYLIST" })
                put("group_order", if (s.groupSort == DesktopSettings.SORT_NAME) "NAME" else "PLAYLIST")
                put("idle_hours", s.idleHours)
                put("audio_delay_ms", s.audioDelayMs)
                put("adult_lock", s.adultLock)
                put("protect_settings", s.protectSettings)
                put("subtitle_language", s.subtitleLanguage)
                put("subtitle_size", s.subtitleSize)
                put("subtitle_color", s.subtitleColor)
                put("subtitle_background", s.subtitleBackground)
                put("vod_order", s.vodOrder)
                put("auto_refresh_hours", s.autoRefreshHours)
                put("resume_last_channel", s.resumeLastChannel)
                put("ask_profile_on_start", s.askProfileOnStart)
                put("buffer_size", BUFFERS_MS.indexOfFirst { s.networkCacheMs <= it }.let { if (it < 0) BUFFERS_MS.lastIndex else it })
            }
        }
        return pretty.encodeToString(JsonObject.serializer(), root)
    }

    /** The network caches of the settings screen, in the order of the TV's small, normal and large buffer. */
    val BUFFERS_MS = listOf(1_000, 3_000, 8_000)

    private fun JsonObjectBuilder.putPersonal(me: Personal, playlist: Long) {
        putJsonArray("favorites") { me.favoritesOf(playlist).forEach { add(it) } }
        putJsonArray("favoriteLists") {
            for (l in me.listsOf(playlist)) addJsonObject {
                put("name", l.name)
                putJsonArray("channels") { l.channels.forEach { add(it) } }
            }
        }
        putJsonArray("watchlist") {
            for (w in me.watchlistOf(playlist)) addJsonObject { put("kind", w.kind); put("providerId", w.providerId) }
        }
    }

    private fun restorePersonal(me: Personal, playlist: Long, o: JsonObject): Personal {
        val watch = o.objects("watchlist").mapNotNull { w -> WatchItem(w.str("kind") ?: return@mapNotNull null, w.str("providerId") ?: return@mapNotNull null) }
        var lists = me.listsOf(playlist)
        for (l in o.objects("favoriteLists")) {
            val name = l.str("name")?.ifBlank { null } ?: continue
            val urls = l.texts("channels")
            lists = if (lists.none { it.name == name }) lists + OwnList(name, urls.distinct())
            else lists.map { if (it.name == name) it.copy(channels = (it.channels + urls).distinct()) else it }
        }
        return me.copy(
            favorites = me.favorites + (playlist to (me.favoritesOf(playlist) + o.texts("favorites")).distinct()),
            watchlist = me.watchlist + (playlist to (me.watchlistOf(playlist) + watch).distinct()),
            lists = me.lists + (playlist to lists),
        )
    }

    /** Adds the profiles that are missing (by name and kind); returns the backup's ids with those used here. */
    private fun restoreProfiles(data: AppData, root: JsonObject): Pair<AppData, Map<Long, Long>> {
        var d = data
        val ids = HashMap<Long, Long>()
        for (o in root.objects("profiles")) {
            val id = o.long("id") ?: continue
            if (id == Profile.MAIN_ID) continue
            val name = o.str("name").orEmpty()
            val kids = o.bool("kids")
            ids[id] = d.profiles.firstOrNull { it.name == name && it.kids == kids }?.id ?: run {
                val next = maxOf(Profile.MAIN_ID, d.profiles.maxOfOrNull { it.id } ?: 0) + 1
                fun allowed(key: String) = o.str(key)?.let { if (it.isEmpty()) emptyList() else it.split('\n') }
                d = d.copy(profiles = d.profiles + Profile(next, name, o.int("color") ?: Profile.DEFAULT_COLOR, kids, allowed("allowedLive"), allowed("allowedMovies"), allowed("allowedSeries")))
                next
            }
        }
        return d to ids
    }

    /** What a restore did: the new data and how many playlists were added. */
    data class Restored(val data: AppData, val added: Int)

    /**
     * Merges the backup [text] into [data].
     * @throws BackupPasswordNeeded for an encrypted backup without [password]
     * @throws PlaylistException for a wrong password or a file that is not a backup
     */
    fun restore(text: String, data: AppData, password: String? = null): Restored {
        val plain = when {
            !BackupCrypto.isEncrypted(text) -> text
            password.isNullOrEmpty() -> throw BackupPasswordNeeded()
            else -> BackupCrypto.decrypt(text, password)
        }
        val root = runCatching { Json.parseToJsonElement(plain).jsonObject }.getOrNull()
        if (root == null || root.str("format") != FORMAT) {
            throw PlaylistException(tx("Bu dosya bir ELM IPTV yedeği değil.", "This file is not an ELM IPTV backup."))
        }
        val (withProfiles, profileIds) = restoreProfiles(data, root)
        var d = withProfiles
        var added = 0
        for (o in root.objects("playlists")) {
            val type = o.str("type") ?: continue
            if (type != SavedPlaylist.TYPE_M3U && type != SavedPlaylist.TYPE_XTREAM && type != SavedPlaylist.TYPE_CAMERAS) continue
            val url = o.str("url").orEmpty()
            val user = o.str("username").orEmpty()
            val xtream = type == SavedPlaylist.TYPE_XTREAM
            val match = d.playlists.firstOrNull {
                it.type == type && (if (xtream) it.server == url && it.username == user else it.url == url)
            }
            val id = match?.id ?: run {
                val newId = (d.playlists.maxOfOrNull { it.id } ?: 0L) + 1
                val p = SavedPlaylist(
                    id = newId,
                    name = o.str("name")?.ifBlank { null } ?: if (type == SavedPlaylist.TYPE_CAMERAS) io.github.ta3hrj.elm.core.Cameras.group() else url,
                    type = type,
                    url = if (xtream) "" else url,
                    server = if (xtream) url else "",
                    username = user,
                    password = o.str("password").orEmpty(),
                    userAgent = o.str("userAgent"),
                    guideUrl = o.str("epgUrl").orEmpty(),
                    liveFormat = o.str("liveFormat") ?: "ts",
                    guideShiftMinutes = o.int("guideShiftMinutes") ?: 0,
                )
                added++
                d = d.copy(playlists = d.playlists + p)
                newId
            }
            val (flags, vodFlags) = o.objects("groupFlags").partition { (it.str("scope") ?: "live") == "live" }
            val hidden = o.objects("hiddenChannels").mapNotNull { it.str("streamUrl") }
            val links = o.objects("epgOverrides").mapNotNull { x -> x.str("streamUrl")?.let { it to x.str("epgKey").orEmpty() } }
            d = d.copy(
                hiddenGroups = d.hiddenGroups + (id to (d.hiddenGroupsOf(id) + flags.filter { it.bool("hidden") }.mapNotNull { it.str("name") }).distinct()),
                lockedGroups = d.lockedGroups + (id to (d.lockedGroupsOf(id) + flags.filter { it.bool("locked") }.mapNotNull { it.str("name") }).distinct()),
                hiddenChannels = d.hiddenChannels + (id to (d.hiddenChannelsOf(id) + hidden).distinct()),
                guideLinks = d.guideLinks + (id to d.guideLinksOf(id) + links),
            )
            for (f in vodFlags) {
                val name = f.str("name") ?: continue
                val scope = f.str("scope") ?: continue
                val old = d.vodFlagsOf(id).firstOrNull { it.scope == scope && it.name == name }
                d = d.withVodFlag(id, VodFlag(scope, name, locked = f.bool("locked") || old?.locked == true, hidden = f.bool("hidden") || old?.hidden == true))
            }
            d = d.withPersonal(Profile.MAIN_ID, restorePersonal(d.personal(Profile.MAIN_ID), id, o))
            for (x in o.objects("profileData")) {
                val profile = x.long("profile")?.let { profileIds[it] } ?: continue
                d = d.withPersonal(profile, restorePersonal(d.personal(profile), id, x))
            }
        }
        root["settings"]?.let { it as? JsonObject }?.let { st ->
            var s = d.settings
            val salt = st.str("pin_salt")
            val hash = st.str("pin_hash")
            if (!salt.isNullOrEmpty() && !hash.isNullOrEmpty()) s = s.copy(pinSalt = salt, pinHash = hash, pinFails = 0, pinLockedUntil = 0)
            when (st.str("language")) {
                "TURKISH" -> s = s.copy(language = "tr")
                "ENGLISH" -> s = s.copy(language = "en")
                "SYSTEM" -> s = s.copy(language = "system")
            }
            when (st.str("channel_order")) {
                "PLAYLIST" -> s = s.copy(channelSort = DesktopSettings.SORT_LIST)
                "NUMBER" -> s = s.copy(channelSort = DesktopSettings.SORT_NUMBER)
                "NAME" -> s = s.copy(channelSort = DesktopSettings.SORT_NAME)
            }
            when (st.str("group_order")) {
                "PLAYLIST" -> s = s.copy(groupSort = DesktopSettings.SORT_LIST)
                "NAME" -> s = s.copy(groupSort = DesktopSettings.SORT_NAME)
            }
            s = s.copy(
                idleHours = st.int("idle_hours")?.coerceIn(0, 24) ?: s.idleHours,
                audioDelayMs = st.int("audio_delay_ms")?.coerceIn(-500, 500) ?: s.audioDelayMs,
                subtitleSize = st.int("subtitle_size")?.coerceIn(0, 3) ?: s.subtitleSize,
                subtitleColor = st.int("subtitle_color")?.coerceIn(0, 1) ?: s.subtitleColor,
                subtitleBackground = st.int("subtitle_background")?.coerceIn(0, 2) ?: s.subtitleBackground,
                vodOrder = VodOrder.entries.firstOrNull { it.name == st.str("vod_order") }?.name ?: s.vodOrder,
                autoRefreshHours = st.int("auto_refresh_hours")?.coerceIn(0, 168) ?: s.autoRefreshHours,
                networkCacheMs = st.int("buffer_size")?.let { BUFFERS_MS.getOrNull(it) } ?: s.networkCacheMs,
                resumeLastChannel = st.boolOrNull("resume_last_channel") ?: s.resumeLastChannel,
                askProfileOnStart = st.boolOrNull("ask_profile_on_start") ?: s.askProfileOnStart,
            )
            st.boolOrNull("adult_lock")?.let { s = s.copy(adultLock = it) }
            (st["subtitle_language"] as? JsonPrimitive)?.contentOrNull?.let { s = s.copy(subtitleLanguage = it) }
            st.boolOrNull("protect_settings")?.let { s = s.copy(protectSettings = it) }
            if (d.settings.activePlaylistId == 0L && d.playlists.isNotEmpty()) s = s.copy(activePlaylistId = d.playlists.first().id)
            d = d.copy(settings = s)
        }
        return Restored(d, added)
    }

    private val pretty = Json { prettyPrint = true }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.boolOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.bool(key: String): Boolean = boolOrNull(key) ?: false
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.objects(key: String): List<JsonObject> = array(key).filterIsInstance<JsonObject>()
    private fun JsonObject.texts(key: String): List<String> = array(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
}

/**
 * Optional password for backup files (they hold the playlists' logins), the same as the TV app's:
 * AES-256-GCM with a key from PBKDF2-HMAC-SHA1; salt, IV and iteration count travel in the file.
 */
object BackupCrypto {
    const val FORMAT = "elm-iptv-backup-encrypted"
    private const val ITERATIONS = 400_000
    private const val KDF = "PBKDF2WithHmacSHA1"

    fun isEncrypted(text: String): Boolean = runCatching {
        (Json.parseToJsonElement(text).jsonObject["format"] as? JsonPrimitive)?.content == FORMAT
    }.getOrElse { false }

    fun encrypt(plain: String, password: String, iterations: Int = ITERATIONS): String {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv))
        val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val o = buildJsonObject {
            put("format", FORMAT)
            put("version", 1)
            put("kdf", KDF)
            put("iterations", iterations)
            put("salt", b64(salt))
            put("iv", b64(iv))
            put("data", b64(data))
        }
        return Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), o)
    }

    fun decrypt(text: String, password: String): String {
        val o = Json.parseToJsonElement(text).jsonObject
        fun field(key: String) = o[key]?.jsonPrimitive?.content ?: throw PlaylistException(tx("Yedek dosyası bozuk.", "The backup file is damaged."))
        val iterations = BackupLimits.checkIterations(o["iterations"]?.jsonPrimitive?.intOrNull ?: ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, unb64(field("salt")), iterations), GCMParameterSpec(128, unb64(field("iv"))))
        return try {
            cipher.doFinal(unb64(field("data"))).toString(Charsets.UTF_8)
        } catch (e: AEADBadTagException) {
            throw PlaylistException(tx("Yedek parolası yanlış.", "Wrong backup password."))
        }
    }

    private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }

    private fun b64(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String) = java.util.Base64.getDecoder().decode(text)
}
