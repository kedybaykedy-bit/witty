package net.wp.client.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.wp.client.core.Core
import net.wp.client.core.Phase

@Composable
fun App(initialChat: String? = null) {
    val conn by Core.conn.collectAsStateWithLifecycle()
    val locked by Core.locked.collectAsStateWithLifecycle()
    var route by rememberSaveable { mutableStateOf(if (initialChat != null) "chat:$initialChat" else "tabs") }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var searchSeed by rememberSaveable { mutableStateOf("") }

    if (locked) {
        LockScreen()
        return
    }

    val pairing = conn.phase == Phase.NEED_PAIR || conn.phase == Phase.PAIRING ||
        conn.phase == Phase.BOOT || conn.phase == Phase.LOGGED_OUT

    if (pairing) {
        PairScreen(conn)
        return
    }

    BackHandler(enabled = route != "tabs") { route = "tabs" }

    BackHandler(enabled = route == "tabs" && tab != 0) { tab = 0 }

    when {
        route.startsWith("chat:") -> {
            val jid = route.removePrefix("chat:")
            ChatScreen(
                jid,
                onBack = { route = "tabs" },
                onOpenGroup = { route = "group:$it" },
                onOpenContact = { route = "contact:$it" },
            )
        }
        route.startsWith("group:") -> {
            val jid = route.removePrefix("group:")
            GroupInfoScreen(jid, onBack = { route = "tabs" }, onOpenChat = { route = "chat:$it" })
        }
        route == "settings" -> SettingsScreen(
            onBack = { route = "tabs" },
            onOpenPrivacy = { route = "privacy" },
        )
        route.startsWith("contact:") -> {
            val jid = route.removePrefix("contact:")
            ContactInfoScreen(jid, onBack = { route = "tabs" }, onOpenChat = { route = "chat:$it" })
        }
        route == "privacy" -> PrivacyScreen(onBack = { route = "settings" })
        route == "search" -> SearchScreen(
            onBack = { route = "tabs" },
            onOpen = { route = "chat:$it" },
            initialQuery = searchSeed,
        )
        route == "newchat" -> NewChatScreen(
            onBack = { route = "tabs" },
            onOpen = { route = "chat:$it" },
            onCreateGroup = { route = "newgroup" },
        )
        route == "newgroup" -> NewGroupScreen(
            onBack = { route = "newchat" },
            onDone = { jid -> route = "chat:$jid" },
        )
        else -> Scaffold(
            bottomBar = { CompactNavBar(tab) { tab = it } },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                AnimatedContent(targetState = tab, label = "tabs") { t ->
                    when (t) {
                        0 -> ChatsScreen(
                            onOpen = { route = "chat:$it" },
                            onNew = { route = "newchat" },
                            onSettings = { route = "settings" },
                            onSearch = { q -> searchSeed = q; route = "search" },
                        )
                        1 -> StatusScreen()
                        else -> SettingsScreen(onBack = null, onOpenPrivacy = { route = "privacy" })
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactNavBar(tab: Int, onSelect: (Int) -> Unit) {
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(58.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavTab(Modifier.weight(1f), "Sohbet", Icons.Default.Home, tab == 0) { onSelect(0) }
            NavTab(Modifier.weight(1f), "Durum", Icons.Default.DateRange, tab == 1) { onSelect(1) }
            NavTab(Modifier.weight(1f), "Ben", Icons.Default.AccountCircle, tab == 2) { onSelect(2) }
        }
    }
}

@Composable
private fun NavTab(mod: Modifier, label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        mod.fillMaxHeight().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp), tint = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}
