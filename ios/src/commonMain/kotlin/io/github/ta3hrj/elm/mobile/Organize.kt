package io.github.ta3hrj.elm.mobile

import io.github.ta3hrj.elm.core.Catchup
import io.github.ta3hrj.elm.core.Channel
import io.github.ta3hrj.elm.core.ConnectionTest
import io.github.ta3hrj.elm.core.EpgProgramme
import io.github.ta3hrj.elm.core.PlaylistException
import io.github.ta3hrj.elm.core.Redact
import io.github.ta3hrj.elm.core.Versions
import io.github.ta3hrj.elm.core.XtreamAccount
import io.github.ta3hrj.elm.core.tx
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Arranging the lists, and the smaller parts of AppModel around them.

// Own lists

fun AppModel.ownLists(): List<OwnList> = me.lists[playlist?.id].orEmpty()

fun AppModel.channelsOf(list: OwnList): List<Channel> = index.find(list.channels)

private fun AppModel.editLists(change: (List<OwnList>) -> List<OwnList>) {
    val id = playlist?.id ?: return
    updateMe { it.copy(lists = it.lists + (id to change(it.lists[id].orEmpty()))) }
}

fun AppModel.newList(name: String) = editLists { lists -> name.trim().let { clean -> if (clean.isEmpty() || lists.any { it.name == clean }) lists else lists + OwnList(clean, emptyList()) } }

/** Makes the list when there is none by that name. */
fun AppModel.addToList(name: String, channel: Channel) = editLists { lists ->
    val clean = name.trim()
    when {
        clean.isEmpty() -> lists
        lists.none { it.name == clean } -> lists + OwnList(clean, listOf(channel.streamUrl))
        else -> lists.map { if (it.name == clean) it.copy(channels = (it.channels + channel.streamUrl).distinct()) else it }
    }
}

fun AppModel.removeFromList(name: String, channel: Channel) = editLists { lists -> lists.map { if (it.name == name) it.copy(channels = it.channels - channel.streamUrl) else it } }

fun AppModel.deleteList(name: String) = editLists { lists -> lists.filter { it.name != name } }

/** False when the name is taken. */
fun AppModel.renameList(old: String, new: String): Boolean {
    val clean = new.trim()
    if (clean.isEmpty() || ownLists().any { it.name == clean }) return clean == old
    editLists { lists -> lists.map { if (it.name == old) it.copy(name = clean) else it } }
    return true
}

/** One place up (−1) or down (+1), in the favorites ([list] null) or an own list. */
fun AppModel.move(list: String?, channel: Channel, step: Int) {
    val id = playlist?.id ?: return
    // Entries that are not in the playlist any more are not seen, so they are jumped over.
    val seen = index.find((if (list == null) me.favorites[id] else ownLists().firstOrNull { it.name == list }?.channels).orEmpty()).map { it.streamUrl }
    val other = seen.getOrNull(seen.indexOf(channel.streamUrl) + step) ?: return
    fun moved(urls: List<String>) = urls.map { when (it) { channel.streamUrl -> other; other -> channel.streamUrl; else -> it } }
    if (list == null) updateMe { it.copy(favorites = it.favorites + (id to moved(it.favorites[id].orEmpty()))) }
    else editLists { lists -> lists.map { if (it.name == list) it.copy(channels = moved(it.channels)) else it } }
}

fun AppModel.clearHistory() {
    updateMe { it.copy(recent = emptyMap(), progress = emptyMap()) }
    message = tx("İzleme geçmişi silindi.", "Watch history cleared.")
}

/** Channels with an archive. */
fun hasArchive(channel: Channel): Boolean = Catchup.availableDays(channel.catchupDays, channel.catchupType) > 0

// Hiding and locking

fun AppModel.hideChannel(channel: Channel) {
    val id = playlist?.id ?: return
    update { it.copy(hiddenChannels = it.hiddenChannels + (id to it.hiddenChannels[id].orEmpty() + (channel.streamUrl to channel.name))) }
    rearrange()
}

fun AppModel.showChannel(streamUrl: String) {
    val id = playlist?.id ?: return
    update { it.copy(hiddenChannels = it.hiddenChannels + (id to it.hiddenChannels[id].orEmpty() - streamUrl)) }
    rearrange()
}

fun AppModel.setGroup(scope: String, name: String, hidden: Boolean? = null, locked: Boolean? = null) {
    val id = playlist?.id ?: return
    update { d -> d.withFlag(id, scope, name) { it.copy(hidden = hidden ?: it.hidden, locked = locked ?: it.locked) } }
    rearrange()
}

fun AppModel.flagOf(scope: String, name: String): GroupFlag? = data.flagsOf(playlist?.id ?: 0).firstOrNull { it.scope == scope && it.name == name }

/** Every category of the playlist, whatever may be seen now. */
fun AppModel.categories(scope: String): List<String> = categoriesOf(scope).distinct().sorted()

/** A setting that changes what the lists show. */
fun AppModel.setLists(change: (MobileSettings) -> MobileSettings) {
    setSettings(change)
    rearrange()
}

fun AppModel.setHideAdult(hide: Boolean) = setLists { it.copy(hideAdult = hide) }

// PIN

val AppModel.hasPin: Boolean get() = Pin.isSet(data.settings)

/** Does [then] at once when nothing is locked, else after the PIN. */
fun AppModel.askPin(then: () -> Unit) {
    if (!hasPin || unlocked) then() else pinRequest = then
}

val AppModel.settingsNeedPin: Boolean get() = hasPin && !unlocked && (data.settings.protectSettings || profile.kids)

/** Returns null for the right PIN, else what to say. */
fun AppModel.enterPin(pin: String): String? {
    val waiting = Pin.waitMs(data.settings, now())
    if (waiting > 0) return tx("Çok fazla yanlış deneme. ${waiting / 1000 + 1} sn bekleyin.", "Too many wrong tries. Wait ${waiting / 1000 + 1} s.")
    val check = Pin.check(data.settings, pin, now())
    update { it.copy(settings = check.settings) }
    if (check.ok) {
        unlocked = true
        rearrange()
        return null
    }
    val wait = Pin.waitMs(check.settings, now())
    return if (wait > 0) tx("PIN yanlış. ${wait / 1000} sn bekleyin.", "Wrong PIN. Wait ${wait / 1000} s.") else tx("PIN yanlış.", "Wrong PIN.")
}

fun AppModel.setPin(pin: String) {
    update { it.copy(settings = Pin.set(it.settings, pin)) }
    unlocked = true
    rearrange()
}

fun AppModel.clearPin() {
    update { it.copy(settings = Pin.clear(it.settings)) }
    unlocked = true
    rearrange()
}

fun AppModel.lockNow() {
    if (!hasPin || !unlocked) return
    unlocked = false
    rearrange(hide = true)
}

// Profiles

fun AppModel.profiles(): List<Profile> = listOf(Profile.MAIN) + data.profiles

/** Leaving a kids profile needs the PIN. */
fun AppModel.switchProfile(target: Profile) {
    if (profile.kids && !target.kids) askPin { useProfile(target) } else useProfile(target)
}

private fun AppModel.useProfile(target: Profile) {
    val wasChoosing = choosingProfile
    choosingProfile = false
    if (target.id != profile.id) {
        update { it.copy(settings = it.settings.copy(activeProfileId = target.id)) }
        if (target.kids && hasPin) unlocked = false
        rearrange(hide = true)
    } else if (wasChoosing) {
        ready()
    }
}

fun AppModel.saveProfile(p: Profile) {
    val clean = p.copy(name = p.name.trim())
    update { d ->
        if (d.profiles.any { it.id == p.id }) d.copy(profiles = d.profiles.map { if (it.id == p.id) clean else it })
        else d.copy(profiles = d.profiles + clean.copy(id = maxOf(Profile.MAIN_ID, d.profiles.maxOfOrNull { it.id } ?: 0) + 1))
    }
    if (p.id == profile.id) rearrange(hide = true)
}

fun AppModel.deleteProfile(p: Profile) {
    val active = p.id == profile.id
    update { d ->
        d.copy(
            profiles = d.profiles.filter { it.id != p.id }, profileData = d.profileData - p.id,
            settings = if (active) d.settings.copy(activeProfileId = Profile.MAIN_ID) else d.settings,
        )
    }
    if (active) rearrange(hide = true)
}

// Guide channels chosen by hand

/** The guide channel chosen for [channel]: its id, "" for none, or null when it is found automatically. */
fun AppModel.guideLinkOf(channel: Channel): String? = data.guideLinks[playlist?.id]?.get(channel.streamUrl)

fun AppModel.setGuideLink(channel: Channel, source: String?) {
    val id = playlist?.id ?: return
    update {
        val links = it.guideLinks[id].orEmpty()
        it.copy(guideLinks = it.guideLinks + (id to if (source == null) links - channel.streamUrl else links + (channel.streamUrl to source)))
    }
    message = tx("Yayın akışı yeniden okunuyor…", "Reading the guide again…")
    loadGuide(refresh = false)
}

// Reminders

fun AppModel.reminderOf(channel: Channel, p: EpgProgramme): Reminder? =
    data.reminders.firstOrNull { it.playlistId == playlist?.id && it.streamUrl == channel.streamUrl && it.start == p.start }

fun AppModel.toggleReminder(channel: Channel, p: EpgProgramme) {
    val id = playlist?.id ?: return
    reminderOf(channel, p)?.let { return removeReminder(it) }
    val r = Reminder((data.reminders.maxOfOrNull { it.id } ?: 0) + 1, id, channel.streamUrl, channel.name, p.title, p.start, p.stop)
    device.remind(r.id, p.title, channel.name, maxOf(p.start - REMIND_BEFORE_MS, now() + 1_000)) { allowed ->
        if (allowed) {
            update { d -> d.copy(reminders = (d.reminders + r).sortedBy { it.start }) }
            message = tx("Program başlamadan 1 dakika önce bildirim gelir.", "A notification comes a minute before it starts.")
        } else {
            message = tx("Telefon bildirimlere izin vermiyor: Ayarlar → Bildirimler → ELM IPTV.", "The phone does not allow notifications: Settings → Notifications → ELM IPTV.")
        }
    }
}

fun AppModel.removeReminder(r: Reminder) {
    device.forgetReminder(r.id)
    update { d -> d.copy(reminders = d.reminders - r) }
}

private const val REMIND_BEFORE_MS = 60_000L

/** The notification was touched. */
fun AppModel.openReminder(id: Long) {
    val r = data.reminders.firstOrNull { it.id == id } ?: return
    if (playlist?.id != r.playlistId || index.all.isEmpty() || choosingProfile) {
        waiting = id
        if (playlist?.id != r.playlistId) selectPlaylist(r.playlistId)
        return
    }
    removeReminder(r)
    val channel = index.find(listOf(r.streamUrl)).firstOrNull()
    if (channel != null) watch(channel, index.all) else message = tx("${r.channelName} bu profilde açılamıyor.", "${r.channelName} cannot be opened in this profile.")
}

// The provider and the app itself

/** @throws PlaylistException with what to tell the user */
suspend fun AppModel.account(p: SavedPlaylist): XtreamAccount = library.account(p)

suspend fun AppModel.testConnection(): ConnectionTest.Result? {
    val p = playlist ?: return null
    val channel = index.all.firstOrNull { it.streamUrl.startsWith("http") }
    return ConnectionTest(http, p.userAgent?.ifBlank { null } ?: AppModel.USER_AGENT).run(if (p.isXtream) p.xtream().server.let { if ("://" in it) it else "http://$it" } else channel?.streamUrl ?: p.url, channel?.streamUrl)
}

/** Hands what is on the screen to another player; this one stops, because many logins allow one connection. */
fun AppModel.openExternally(player: ExternalPlayer) {
    val url = address ?: return
    device.openApp(player.address(url)) { opened ->
        if (opened) stopWatching() else message = tx("${player.label} bu telefonda yok.", "${player.label} is not on this phone.")
    }
}

private const val DAY_MS = 86_400_000L

/** Once a day: whether there is a newer version. Nothing is installed; the user is shown where it is. */
fun AppModel.checkVersion(asked: Boolean = false) {
    if (updateUrl.isEmpty() || (!asked && now() - data.settings.updateCheckedAt < DAY_MS)) return
    scope.launch {
        val latest = runCatching {
            http.get(updateUrl, "ELM-IPTV/$APP_VERSION (iOS)") { answer -> if (answer.ok) (json.parseToJsonElement(answer.text()) as JsonObject)["version"].let { (it as JsonPrimitive).content } else null }
        }.getOrNull()
        if (latest == null) {
            if (asked) message = tx("Güncelleme sunucusuna ulaşılamadı.", "Could not reach the update server.")
            return@launch
        }
        setSettings { it.copy(updateCheckedAt = now()) }
        val later = data.settings.run { updateLater == latest && now() - updateLaterAt < 3 * DAY_MS }
        newVersion = latest.takeIf { Versions.isNewer(it, APP_VERSION) && (asked || !later) }
        if (asked && newVersion == null) message = tx("ELM IPTV güncel ($APP_VERSION).", "ELM IPTV is up to date ($APP_VERSION).")
    }
}

fun AppModel.postponeVersion() {
    val version = newVersion ?: return
    newVersion = null
    setSettings { it.copy(updateLater = version, updateLaterAt = now()) }
}
