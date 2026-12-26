package app.gamenative.ui

import androidx.compose.runtime.Composable
import app.gamenative.ui.screen.wow.WoWForeverScreen

@Composable
fun RealmDeckLauncher(onLaunch: (String) -> Unit) {
    WoWForeverScreen(onLaunch = onLaunch)
}
