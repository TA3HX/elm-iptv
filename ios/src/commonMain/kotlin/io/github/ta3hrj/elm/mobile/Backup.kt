package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.Cameras
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.tx
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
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
 * This app reads and writes the parts it has: playlists with their logins, favorites, watch later and the language
 * settings. Restoring adds what is missing and never removes anything.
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
                putJsonArray("favorites") { data.favorites[p.id].orEmpty().forEach { add(it) } }
                putJsonArray("watchlist") {
                    for (w in data.watchlist[p.id].orEmpty()) addJsonObject {
                        put("kind", w.kind)
                        put("providerId", w.providerId)
                    }
                }
            }
        }
        putJsonObject("settings") {
            put("language", when (data.settings.language) { "tr" -> "TURKISH"; "en" -> "ENGLISH"; else -> "SYSTEM" })
            put("subtitle_language", data.settings.subtitleLanguage)
        }
    }

    /**
     * @throws BackupPasswordNeeded for an encrypted backup without [password]
     * @throws PlaylistException for a wrong password or a file that is not a backup
     */
    fun restore(text: String, data: MobileData, password: String): Restored {
        val outer = parse(text)
        val root = if (outer.text("format") == FORMAT_ENCRYPTED) parse(open(outer, password)) else outer
        if (root.text("format") != FORMAT) throw notABackup()
        var result = data
        var added = 0
        for (o in root.objects("playlists")) {
            val type = o.text("type")
            if (type != SavedPlaylist.TYPE_M3U && type != SavedPlaylist.TYPE_XTREAM && type != SavedPlaylist.TYPE_CAMERAS) continue
            val address = o.text("url").orEmpty()
            val user = o.text("username").orEmpty()
            val draft = SavedPlaylist(
                id = (result.playlists.maxOfOrNull { it.id } ?: 0) + 1,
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
                result = result.copy(playlists = result.playlists + draft)
                added++
            }
            val favorites = (o["favorites"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val watch = o.objects("watchlist").mapNotNull { w -> WatchItem(w.text("kind") ?: return@mapNotNull null, w.text("providerId") ?: return@mapNotNull null) }
            result = result.copy(
                favorites = result.favorites + (id to (result.favorites[id].orEmpty() + favorites).distinct()),
                watchlist = result.watchlist + (id to (result.watchlist[id].orEmpty() + watch).distinct()),
            )
        }
        (root["settings"] as? JsonObject)?.let { saved ->
            val language = when (saved.text("language")) { "TURKISH" -> "tr"; "ENGLISH" -> "en"; "SYSTEM" -> "system"; else -> result.settings.language }
            result = result.copy(settings = result.settings.copy(language = language, subtitleLanguage = saved.text("subtitle_language") ?: result.settings.subtitleLanguage))
        }
        return Restored(result, added)
    }

    private fun open(outer: JsonObject, password: String): String {
        if (password.isEmpty()) throw BackupPasswordNeeded()
        val iterations = outer.int("iterations") ?: ITERATIONS
        // A made-up file must not keep the phone busy for hours.
        if (iterations !in 1..MAX_ITERATIONS) throw notABackup()
        fun field(name: String) = outer.text(name) ?: throw notABackup()
        return cipher.decrypt(BackupCipher.Sealed(field("salt"), field("iv"), field("data")), password, iterations)
            ?: throw PlaylistException(tx("Yedek parolası yanlış.", "Wrong backup password."))
    }

    private fun parse(text: String): JsonObject = runCatching { Json.parseToJsonElement(text.removePrefix("\uFEFF")) as JsonObject }.getOrElse { throw notABackup() }

    private fun notABackup() = PlaylistException(tx("Bu dosya bir ELM IPTV yedeği değil.", "This file is not an ELM IPTV backup."))

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    companion object {
        const val FORMAT = "elm-iptv-backup"
        const val FORMAT_ENCRYPTED = "elm-iptv-backup-encrypted"
        private const val ITERATIONS = 400_000
        private const val MAX_ITERATIONS = 5_000_000
        private val pretty = Json { prettyPrint = true }
    }
}
