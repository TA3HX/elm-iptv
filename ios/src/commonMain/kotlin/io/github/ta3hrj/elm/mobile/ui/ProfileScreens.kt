package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.VodKind
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.Profile
import io.github.ta3hrj.elm.mobile.Scopes
import io.github.ta3hrj.elm.mobile.askPin
import io.github.ta3hrj.elm.mobile.categories
import io.github.ta3hrj.elm.mobile.clearPin
import io.github.ta3hrj.elm.mobile.deleteProfile
import io.github.ta3hrj.elm.mobile.hasPin
import io.github.ta3hrj.elm.mobile.lockNow
import io.github.ta3hrj.elm.mobile.profiles
import io.github.ta3hrj.elm.mobile.saveProfile
import io.github.ta3hrj.elm.mobile.setLists
import io.github.ta3hrj.elm.mobile.setPin
import io.github.ta3hrj.elm.mobile.switchProfile

@Composable
fun ProfileBadge(profile: Profile, size: Int = 36) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(profile.color)), contentAlignment = Alignment.Center) {
        Text(profile.displayName.take(1).uppercase(), color = Color.White, style = if (size > 40) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleSmall)
    }
}

private fun nameOf(p: Profile) = p.displayName + if (p.kids) tx(" (çocuk)", " (kids)") else ""

/** The profile in use, and changing it. */
@Composable
fun ProfileButton(model: AppModel) {
    var open by remember { mutableStateOf(false) }
    if (model.data.profiles.isEmpty() && !model.hasPin) return
    IconButton(onClick = { open = true }) {
        Box(Modifier.semantics { contentDescription = tx("Profil", "Profile") }) { ProfileBadge(model.profile, 30) }
    }
    if (!open) return
    val switch = model.profiles().map { p -> Entry((if (p.id == model.profile.id) "✓ " else "") + nameOf(p)) { model.switchProfile(p) } }
    val lock = if (!model.hasPin) emptyList() else listOf(if (model.unlocked) Entry(tx("Şimdi kilitle", "Lock now")) { model.lockNow() } else Entry(tx("PIN ile aç", "Unlock with the PIN")) { model.askPin {} })
    MenuDialog(tx("Profil", "Profile"), switch + lock) { open = false }
}

/** "Who is watching?", when the app starts. */
@Composable
fun ProfileChooser(model: AppModel) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(tx("Kim izliyor?", "Who is watching?"), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 16.dp))
        FlowRow(horizontalArrangement = Arrangement.Center) {
            for (p in model.profiles()) {
                Column(Modifier.clip(MaterialTheme.shapes.medium).clickable { model.switchProfile(p) }.padding(14.dp).width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ProfileBadge(p, 68)
                    Text(p.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

/** Settings: the PIN with what it protects, and the profiles. */
@Composable
fun ProfilesPage(model: AppModel, onBack: () -> Unit) {
    var settingPin by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Profile?>(null) }
    var removing by remember { mutableStateOf<Profile?>(null) }
    editing?.let { return ProfileEditor(model, it) { editing = null } }
    val s = model.data.settings
    Column(Modifier.fillMaxSize()) {
        ScreenTitle(tx("Profiller ve PIN", "Profiles and PIN"), onBack)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Note(
                tx(
                    "Her profilin kendi favorileri, listeleri, geçmişi ve kaldığı yerleri vardır. Çocuk profili kilitli ve yetişkin kategorileri hiç görmez; isterseniz yalnızca seçtiğiniz kategorileri görür.",
                    "Each profile has its own favorites, lists, history and progress. A kids profile never sees locked or adult categories and, if you like, only the categories you choose.",
                ),
            )
            for (p in model.profiles()) {
                Row(Modifier.fillMaxWidth().clickable { model.switchProfile(p) }.heightIn(min = 56.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProfileBadge(p)
                    Text(nameOf(p) + if (p.id == model.profile.id) tx(" · etkin", " · active") else "", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 12.dp))
                    if (p.id != Profile.MAIN_ID) {
                        IconButton(onClick = { editing = p }) { Icon(Icons.Filled.Edit, contentDescription = tx("Düzenle", "Edit")) }
                        IconButton(onClick = { removing = p }) { Icon(Icons.Filled.Delete, contentDescription = tx("Sil", "Delete")) }
                    }
                }
            }
            AddRow(tx("Profil ekle", "Add a profile")) { editing = Profile(0, "", Profile.COLORS[model.profiles().size % Profile.COLORS.size]) }
            if (model.data.profiles.isNotEmpty()) SwitchRow(tx("Açılışta profil sor", "Ask for the profile on start"), s.askProfileOnStart) { on -> model.setSettings { it.copy(askProfileOnStart = on) } }

            Section(tx("Ebeveyn kilidi", "Parental lock"))
            Note(
                tx(
                    "PIN ile kategoriler kilitlenebilir: kategoriye uzun dokunun. Uygulamadan 5 dakikadan uzun ayrı kalınca yeniden kilitlenir.",
                    "With a PIN, categories can be locked: touch and hold a category. It locks again after more than 5 minutes away from the app.",
                ),
            )
            Row(Modifier.padding(horizontal = 8.dp)) {
                if (model.hasPin) {
                    TextButton(onClick = { model.askPin { settingPin = true } }) { Text(tx("PIN'i değiştir", "Change the PIN")) }
                    TextButton(onClick = { model.askPin { model.clearPin() } }) { Text(tx("PIN'i kaldır", "Remove the PIN")) }
                    if (model.unlocked) TextButton(onClick = { model.lockNow() }) { Text(tx("Kilitle", "Lock")) }
                } else {
                    TextButton(onClick = { settingPin = true }) { Text(tx("PIN belirle", "Set a PIN")) }
                }
            }
            if (model.hasPin) {
                SwitchRow(tx("Yetişkin kategorileri PIN ile açılsın", "Adult categories open with the PIN"), s.adultLock) { on -> model.askPin { model.setLists { it.copy(adultLock = on) } } }
                SwitchRow(tx("Ayarlar PIN istesin", "Settings ask for the PIN"), s.protectSettings) { on -> model.askPin { model.setSettings { it.copy(protectSettings = on) } } }
            }
        }
    }
    if (settingPin) NewPinDialog({ settingPin = false }) { model.setPin(it) }
    removing?.let { p -> ConfirmDelete(p.displayName, tx("Profilin favorileri, listeleri ve geçmişi silinir.", "The profile's favorites, lists and history are deleted."), { removing = null }) { model.deleteProfile(p) } }
}

@Composable
private fun ProfileEditor(model: AppModel, initial: Profile, onDone: () -> Unit) {
    var p by remember { mutableStateOf(initial) }
    LaunchedEffect(Unit) {
        model.loadVod(VodKind.MOVIE)
        model.loadVod(VodKind.SERIES)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenTitle(if (initial.id == 0L) tx("Yeni profil", "New profile") else tx("Profili düzenle", "Edit the profile"), onDone)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Field(p.name, { p = p.copy(name = it) }, tx("Ad", "Name"), KeyboardType.Text)
            Row(Modifier.padding(vertical = 8.dp)) {
                for (c in Profile.COLORS) {
                    Box(
                        Modifier.padding(end = 10.dp).size(36.dp).clip(CircleShape).background(Color(c))
                            .border(3.dp, if (c == p.color) Color.White else Color.Transparent, CircleShape).clickable { p = p.copy(color = c) },
                    )
                }
            }
            SwitchRow(tx("Çocuk profili", "Kids profile"), p.kids) { p = p.copy(kids = it) }
            if (p.kids) {
                if (!model.hasPin) Note(tx("PIN belirlemezseniz çocuk başka profile geçebilir.", "Without a PIN the child can change to another profile."))
                Allowed(tx("Kanal kategorileri", "Channel categories"), model.categories(Scopes.LIVE), p.allowedLive) { p = p.copy(allowedLive = it) }
                Allowed(tx("Film kategorileri", "Film categories"), model.categories(Scopes.MOVIE), p.allowedMovies) { p = p.copy(allowedMovies = it) }
                Allowed(tx("Dizi kategorileri", "Series categories"), model.categories(Scopes.SERIES), p.allowedSeries) { p = p.copy(allowedSeries = it) }
            }
        }
        Button(
            enabled = p.name.isNotBlank(),
            onClick = {
                model.saveProfile(p)
                onDone()
            },
            modifier = Modifier.fillMaxWidth().padding(16.dp).height(50.dp),
        ) { Text(tx("Kaydet", "Save")) }
    }
}

/** [allowed] null means every category. */
@Composable
private fun Allowed(title: String, categories: List<String>, allowed: List<String>?, onChange: (List<String>?) -> Unit) {
    if (categories.isEmpty()) return
    SwitchRow(tx("$title: hepsi", "$title: all"), allowed == null) { onChange(if (it) null else emptyList()) }
    if (allowed == null) return
    for (c in categories) {
        val on = c in allowed
        Row(Modifier.fillMaxWidth().clickable { onChange(if (on) allowed - c else allowed + c) }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on, { onChange(if (on) allowed - c else allowed + c) })
            Text(c, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
