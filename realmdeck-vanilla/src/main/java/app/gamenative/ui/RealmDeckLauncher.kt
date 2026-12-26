package app.gamenative.ui

import androidx.compose.runtime.Composable
import app.gamenative.ui.screen.wow.RealmDeckVanillaScreen

@Composable
fun RealmDeckLauncher(onLaunch: (String) -> Unit) {
    RealmDeckVanillaScreen(onLaunch = onLaunch)
}
