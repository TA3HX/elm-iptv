package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.BackupLimits
import io.github.ta3hrj.elm.core.Cameras
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.VodOrder
import io.github.ta3hrj.elm.core.tx
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** AES-256-GCM with a key from PBKDF2-HMAC-SHA1. Everything but the text and the password is base64. */
interface BackupCipher {
    class Sealed(val salt: String, val iv: String, val data: String)

    fun encrypt(text: String, password: String, iterations: Int): Sealed?

    /** Null for a wrong password or a changed file. */
    fun decrypt(sealed: Sealed, password: String, iterations: Int): String?
}

/** The backup needs its password before it can be restored. */
class BackupPasswordNeeded : Exception()

/**
 * Backups in the TV app's format ("elm-iptv-backup", version 2), so one made on any device restores on the others.
 * Playlists with their logins, profiles, favorites, own lists, watch later, hidden and locked things, guide matches,
 * the PIN and the settings the versions share. Restoring adds what is missing and never removes anything.
 */
class Backup(private val cipher: BackupCipher) {
    class Restored(val data: MobileData, val added: Int)

    fun build(data: MobileData, now: Long, password: String): String {
        val plain = pretty.encodeToString(JsonObject.serializer(), content(data, now))
        if (password.isEmpty()) return plain
        val sealed = cipher.encrypt(plain, password, ITERATIONS) ?: throw PlaylistException(tx("Yedek şifrelenemedi.", "Could not encrypt the backup."))
        return pretty.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("format", FORMAT_ENCRYPTED)
            put("version", 1)
            put("kdf", "PBKDF2WithHmacSHA1")
            put("iterations", ITERATIONS)
            put("salt", sealed.salt)
            put("iv", sealed.iv)
            put("data", sealed.data)
        })
    }

    private fun content(data: MobileData, now: Long) = buildJsonObject {
        put("format", FORMAT)
        put("version", 2)
        put("createdAt", now)
        put("createdBy", "ios")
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
                    for (f in data.flagsOf(p.id)) addJsonObject {
                        put("scope", f.scope)
                        put("name", f.name)
                        put("locked", f.locked)
                        put("hidden", f.hidden)
                    }
                }
                putJsonArray("hiddenChannels") {
                    for ((url, name) in data.hiddenChannels[p.id].orEmpty()) addJsonObject {
                        put("streamUrl", url)
                        put("name", name)
                    }
                }
                putJsonArray("epgOverrides") {
                    for ((url, key) in data.guideLinks[p.id].orEmpty()) addJsonObject {
                        put("streamUrl", url)
                        put("epgKey", key)
                    }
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
                put("allowedLive", p.allowedLive?.joinToString("\n"))
                put("allowedMovies", p.allowedMovies?.joinToString("\n"))
                put("allowedSeries", p.allowedSeries?.joinToString("\n"))
            }
        }
        val s = data.settings
        putJsonObject("settings") {
            put("language", when (s.language) { "tr" -> "TURKISH"; "en" -> "ENGLISH"; else -> "SYSTEM" })
            if (Pin.isSet(s)) {
                put("pin_salt", s.pinSalt)
                put("pin_hash", s.pinHash)
            }
            put("channel_order", s.channelOrder.name)
            put("group_order", s.groupOrder.name)
            put("vod_order", s.vodOrder.name)
            put("auto_refresh_hours", s.autoRefreshHours)
            put("buffer_size", s.bufferSize)
            put("idle_hours", s.idleHours)
            put("audio_delay_ms", s.audioDelayMs)
            put("resume_last_channel", s.resumeLastChannel)
            put("ask_profile_on_start", s.askProfileOnStart)
            put("adult_lock", s.adultLock)
            put("protect_settings", s.protectSettings)
            put("subtitle_language", s.subtitleLanguage)
            put("subtitle_size", s.subtitleSize)
            put("subtitle_color", s.subtitleColor)
            put("subtitle_background", s.subtitleBackground)
        }
    }

    private fun JsonObjectBuilder.putPersonal(me: Personal, playlist: Long) {
        putJsonArray("favorites") { me.favorites[playlist].orEmpty().forEach { add(it) } }
        putJsonArray("favoriteLists") {
            for (l in me.lists[playlist].orEmpty()) addJsonObject {
                put("name", l.name)
                putJsonArray("channels") { l.channels.forEach { add(it) } }
            }
        }
        putJsonArray("watchlist") {
            for (w in me.watchlist[playlist].orEmpty()) addJsonObject {
                put("kind", w.kind)
                put("providerId", w.providerId)
            }
        }
    }

    private fun restored(me: Personal, playlist: Long, o: JsonObject): Personal {
        val watch = o.objects("watchlist").mapNotNull { w -> WatchItem(w.text("kind") ?: return@mapNotNull null, w.text("providerId") ?: return@mapNotNull null) }
        var lists = me.lists[playlist].orEmpty()
        for (l in o.objects("favoriteLists")) {
            val name = l.text("name")?.ifBlank { null } ?: continue
            val channels = l.texts("channels")
            lists = if (lists.none { it.name == name }) lists + OwnList(name, channels.distinct())
            else lists.map { if (it.name == name) it.copy(channels = (it.channels + channels).distinct()) else it }
        }
        return me.copy(
            favorites = me.favorites + (playlist to (me.favorites[playlist].orEmpty() + o.texts("favorites")).distinct()),
            watchlist = me.watchlist + (playlist to (me.watchlist[playlist].orEmpty() + watch).distinct()),
            lists = me.lists + (playlist to lists),
        )
    }

    /** Adds the profiles that are missing (by name and kind); returns the backup's ids with those used here. */
    private fun restoreProfiles(data: MobileData, root: JsonObject): Pair<MobileData, Map<Long, Long>> {
        var result = data
        val ids = HashMap<Long, Long>()
        for (o in root.objects("profiles")) {
            val id = o.long("id") ?: continue
            if (id == Profile.MAIN_ID) continue
            val name = o.text("name").orEmpty()
            val kids = o.flag("kids") ?: false
            val known = result.profiles.firstOrNull { it.name == name && it.kids == kids }
            ids[id] = known?.id ?: run {
                val next = maxOf(Profile.MAIN_ID, result.profiles.maxOfOrNull { it.id } ?: 0) + 1
                fun allowed(key: String) = o.text(key)?.let { if (it.isEmpty()) emptyList() else it.split('\n') }
                result = result.copy(profiles = result.profiles + Profile(next, name, o.int("color") ?: Profile.DEFAULT_COLOR, kids, allowed("allowedLive"), allowed("allowedMovies"), allowed("allowedSeries")))
                next
            }
        }
        return result to ids
    }

    private fun restored(old: MobileSettings, o: JsonObject): MobileSettings {
        var s = old
        when (o.text("language")) {
            "TURKISH" -> s = s.copy(language = "tr")
            "ENGLISH" -> s = s.copy(language = "en")
            "SYSTEM" -> s = s.copy(language = "system")
        }
        val salt = o.text("pin_salt")
        val hash = o.text("pin_hash")
        if (!salt.isNullOrEmpty() && !hash.isNullOrEmpty()) s = s.copy(pinSalt = salt, pinHash = hash, pinFails = 0, pinLockedUntil = 0)
        return s.copy(
            channelOrder = ListOrder.entries.firstOrNull { it.name == o.text("channel_order") } ?: s.channelOrder,
            groupOrder = ListOrder.entries.firstOrNull { it.name == o.text("group_order") } ?: s.groupOrder,
            vodOrder = VodOrder.entries.firstOrNull { it.name == o.text("vod_order") } ?: s.vodOrder,
            autoRefreshHours = o.int("auto_refresh_hours")?.coerceIn(0, 168) ?: s.autoRefreshHours,
            bufferSize = o.int("buffer_size")?.coerceIn(0, 2) ?: s.bufferSize,
            idleHours = o.int("idle_hours")?.coerceIn(0, 24) ?: s.idleHours,
            audioDelayMs = o.int("audio_delay_ms")?.coerceIn(-AppModel.AUDIO_DELAY_MAX_MS, AppModel.AUDIO_DELAY_MAX_MS) ?: s.audioDelayMs,
            resumeLastChannel = o.flag("resume_last_channel") ?: s.resumeLastChannel,
            askProfileOnStart = o.flag("ask_profile_on_start") ?: s.askProfileOnStart,
            adultLock = o.flag("adult_lock") ?: s.adultLock,
            protectSettings = o.flag("protect_settings") ?: s.protectSettings,
            subtitleLanguage = o.text("subtitle_language") ?: s.subtitleLanguage,
            subtitleSize = o.int("subtitle_size")?.coerceIn(0, 3) ?: s.subtitleSize,
            subtitleColor = o.int("subtitle_color")?.coerceIn(0, 1) ?: s.subtitleColor,
            subtitleBackground = o.int("subtitle_background")?.coerceIn(0, 2) ?: s.subtitleBackground,
        )
    }

    /**
     * @throws BackupPasswordNeeded for an encrypted backup without [password]
     * @throws PlaylistException for a wrong password or a file that is not a backup
     */
    fun restore(text: String, data: MobileData, password: String): Restored {
        if (text.length > BackupLimits.MAX_BYTES) throw BackupLimits.tooLarge()
        val outer = parse(text)
        val root = if (outer.text("format") == FORMAT_ENCRYPTED) parse(open(outer, password)) else outer
        if (root.text("format") != FORMAT) throw notABackup()
        var (result, profileIds) = restoreProfiles(data, root)
        var added = 0
        for (o in root.objects("playlists")) {
            val type = o.text("type")
            if (type != SavedPlaylist.TYPE_M3U && type != SavedPlaylist.TYPE_XTREAM && type != SavedPlaylist.TYPE_CAMERAS) continue
            val address = o.text("url").orEmpty()
            val user = o.text("username").orEmpty()
            val draft = SavedPlaylist(
                id = result.nextId(),
                name = o.text("name")?.ifBlank { null } ?: if (type == SavedPlaylist.TYPE_CAMERAS) Cameras.group() else "ELM",
                type = type,
                url = if (type == SavedPlaylist.TYPE_XTREAM) "" else address,
                server = if (type == SavedPlaylist.TYPE_XTREAM) address else "",
                username = user,
                password = o.text("password").orEmpty(),
                userAgent = o.text("userAgent"),
                guideUrl = o.text("epgUrl").orEmpty(),
                guideShiftMinutes = o.int("guideShiftMinutes") ?: 0,
                liveFormat = o.text("liveFormat") ?: "ts",
            )
            val known = result.playlists.firstOrNull { it.type == type && it.url == draft.url && it.server == draft.server && it.username == user }
            val id = known?.id ?: draft.id
            if (known == null) {
                added++
                result = result.copy(playlists = result.playlists + draft)
            }
            result = result.withPersonal(Profile.MAIN_ID, restored(result.personal(Profile.MAIN_ID), id, o))
            for (own in o.objects("profileData")) {
                val profile = profileIds[own.long("profile") ?: continue] ?: continue
                result = result.withPersonal(profile, restored(result.personal(profile), id, own))
            }
            for (f in o.objects("groupFlags")) {
                val name = f.text("name") ?: continue
                result = result.withFlag(id, f.text("scope") ?: Scopes.LIVE, name) { it.copy(locked = it.locked || f.flag("locked") == true, hidden = it.hidden || f.flag("hidden") == true) }
            }
            fun pairs(key: String, value: String) = o.objects(key).mapNotNull { x -> x.text("streamUrl")?.let { it to x.text(value).orEmpty() } }
            result = result.copy(
                hiddenChannels = result.hiddenChannels + (id to result.hiddenChannels[id].orEmpty() + pairs("hiddenChannels", "name")),
                guideLinks = result.guideLinks + (id to result.guideLinks[id].orEmpty() + pairs("epgOverrides", "epgKey")),
            )
        }
        (root["settings"] as? JsonObject)?.let { result = result.copy(settings = restored(result.settings, it)) }
        return Restored(result, added)
    }

    private fun open(outer: JsonObject, password: String): String {
        if (password.isEmpty()) throw BackupPasswordNeeded()
        val iterations = BackupLimits.checkIterations(outer.int("iterations") ?: ITERATIONS)
        fun field(name: String) = outer.text(name) ?: throw notABackup()
        return cipher.decrypt(BackupCipher.Sealed(field("salt"), field("iv"), field("data")), password, iterations)
            ?: throw PlaylistException(tx("Yedek parolası yanlış.", "Wrong backup password."))
    }

    private fun parse(text: String): JsonObject = runCatching { Json.parseToJsonElement(text.removePrefix("\uFEFF")) as JsonObject }.getOrElse { throw notABackup() }

    private fun notABackup() = PlaylistException(tx("Bu dosya bir ELM IPTV yedeği değil.", "This file is not an ELM IPTV backup."))

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.texts(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    companion object {
        const val FORMAT = "elm-iptv-backup"
        const val FORMAT_ENCRYPTED = "elm-iptv-backup-encrypted"
        private const val ITERATIONS = 400_000
        private val pretty = Json { prettyPrint = true }
    }
}
