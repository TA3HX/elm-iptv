package io.github.ta3hrj.elm.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.ta3hrj.elm.core.tx
import io.github.ta3hrj.elm.mobile.AppModel
import io.github.ta3hrj.elm.mobile.closeMulti
import io.github.ta3hrj.elm.mobile.postponeVersion
import kotlinx.coroutines.delay

enum class Tab { CHANNELS, FILMS, FAVORITES, SEARCH, SETTINGS }

/** [rotate] turns the screen: true for landscape. */
@Composable
fun App(model: AppModel, rotate: (landscape: Boolean) -> Unit = {}, startTab: Tab = Tab.CHANNELS) {
    ElmTheme {
        // Everything is drawn again in the new language when it changes.
        key(model.data.settings.language) {
            CompositionLocalProvider(LocalContentColor provides TextPrimary) {
                // Keeps the tab, the open category and the scroll position while a channel is watched.
                val places = rememberSaveableStateHolder()
                Box(Modifier.fillMaxSize().brandGlow().onTouch { if (model.watching != null || model.multi != null) model.guard.touch() }) {
                    val watching = model.watching
                    val multi = model.multi
                    when {
                        watching != null -> PlayerScreen(model, watching, rotate)
                        multi != null -> MultiScreen(model, multi)
                        model.playlist == null -> WelcomeScreen(model)
                        model.choosingProfile -> ProfileChooser(model)
                        else -> places.SaveableStateProvider("shell") { Shell(model, startTab) }
                    }
                    Message(model)
                    PinRequest(model)
                    NewVersion(model)
                    StillWatching(model)
                }
            }
        }
    }
}

/** Hears every touch, also those the buttons take. */
private fun Modifier.onTouch(action: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) action()
    }
}

@Composable
private fun StillWatching(model: AppModel) {
    if (!model.guard.asking) return
    AlertDialog(
        onDismissRequest = { model.guard.touch() },
        title = { Text(tx("Hâlâ izliyor musunuz?", "Still watching?")) },
        text = { Text(tx("Yanıt gelmezse yayın 2 dakika içinde kapanır.", "Without an answer the stream closes in 2 minutes.")) },
        confirmButton = { TextButton(onClick = { model.guard.touch() }) { Text(tx("Evet, devam et", "Yes, go on")) } },
        dismissButton = {
            TextButton(onClick = {
                model.stopWatching()
                model.closeMulti()
            }) { Text(tx("Kapat", "Close")) }
        },
    )
}

@Composable
private fun NewVersion(model: AppModel) {
    val version = model.newVersion ?: return
    val browser = LocalUriHandler.current
    if (model.watching != null || model.multi != null) return
    AlertDialog(
        onDismissRequest = { model.postponeVersion() },
        title = { Text(tx("Yeni sürüm: $version", "New version: $version")) },
        text = { Text(tx("Bu uygulama kendini güncelleyemez. Yeni .ipa dosyası indirme sayfasında; ilk kurulumdaki yolla üzerine kurulur, ayarlar kalır.", "This app cannot update itself. The new .ipa file is on the download page; install it over this one as you did the first time, your settings stay.")) },
        confirmButton = {
            TextButton(onClick = {
                model.postponeVersion()
                browser.openUri("https://github.com/TA3HX/elm-iptv/releases/latest")
            }) { Text(tx("İndirme sayfası", "Download page")) }
        },
        dismissButton = { TextButton(onClick = { model.postponeVersion() }) { Text(tx("Sonra", "Later")) } },
    )
}

@Composable
private fun Shell(model: AppModel, startTab: Tab) {
    var chosen by rememberSaveable { mutableStateOf(startTab) }
    // A camera list has no films.
    val tab = if (chosen == Tab.FILMS && model.playlist?.isCameras == true) Tab.CHANNELS else chosen
    val places = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            places.SaveableStateProvider(tab.name) {
                when (tab) {
                    Tab.CHANNELS -> ChannelsScreen(model)
                    Tab.FILMS -> VodScreen(model)
                    Tab.FAVORITES -> FavoritesScreen(model)
                    Tab.SEARCH -> SearchScreen(model)
                    Tab.SETTINGS -> SettingsScreen(model)
                }
            }
        }
        model.busy?.let { text ->
            Text(text, color = Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        NavigationBar(containerColor = Panel) {
            for (t in Tab.entries) {
                if (t == Tab.FILMS && model.playlist?.isCameras == true) continue
                NavigationBarItem(
                    selected = t == tab,
                    onClick = { chosen = t },
                    icon = { Icon(t.icon, contentDescription = null) },
                    label = { Text(t.label, maxLines = 1) },
                )
            }
        }
    }
}

private val Tab.icon: ImageVector
    get() = when (this) {
        Tab.CHANNELS -> Icons.Filled.LiveTv
        Tab.FILMS -> Icons.Filled.Movie
        Tab.FAVORITES -> Icons.Filled.Star
        Tab.SEARCH -> Icons.Filled.Search
        Tab.SETTINGS -> Icons.Filled.Settings
    }

private val Tab.label: String
    get() = when (this) {
        Tab.CHANNELS -> tx("Kanallar", "Channels")
        Tab.FILMS -> tx("Filmler", "Films")
        Tab.FAVORITES -> tx("Favoriler", "Favorites")
        Tab.SEARCH -> tx("Ara", "Search")
        Tab.SETTINGS -> tx("Ayarlar", "Settings")
    }

@Composable
private fun Message(model: AppModel) {
    val text = model.message ?: return
    LaunchedEffect(text) {
        delay(8_000)
        model.message = null
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp), contentAlignment = Alignment.TopCenter) {
        Snackbar(
            containerColor = Panel,
            contentColor = TextPrimary,
            action = { TextButton(onClick = { model.message = null }) { Text(tx("Tamam", "OK")) } },
            modifier = Modifier.semantics { contentDescription = text },
        ) { Text(text) }
    }
}

@Composable
fun EmptyNote(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
