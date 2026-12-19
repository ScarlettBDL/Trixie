package app.trixie.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private class TabItem(val label: String, val selected: ImageVector, val unselected: ImageVector)

private val tabs = listOf(
    TabItem("Chats", Icons.Filled.ChatBubble, Icons.Outlined.ChatBubbleOutline),
    TabItem("Contactos", Icons.Filled.People, Icons.Outlined.People),
    TabItem("Perfil", Icons.Filled.Person, Icons.Outlined.Person),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel) {
    val tab = vm.homeTab
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Trixie", fontWeight = FontWeight.Bold)
                        if (!vm.online) {
                            Text(
                                text = "Sin conexión",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else if (!vm.registered) {
                            Text(
                                text = "Conectando…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, item ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { vm.homeTab = index },
                        icon = {
                            Icon(
                                imageVector = if (tab == index) item.selected else item.unselected,
                                contentDescription = item.label,
                            )
                        },
                        label = { Text(item.label) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (tab != 2) {
                FloatingActionButton(onClick = { vm.go(Route.AddContact) }) {
                    Icon(Icons.Filled.Add, contentDescription = "Añadir contacto")
                }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            when (tab) {
                0 -> ChatsTab(vm)
                1 -> ContactsTab(vm)
                else -> ProfileTab(vm)
            }
        }
    }
}

@Composable
private fun ChatsTab(vm: AppViewModel) {
    val conversations = vm.contacts
        .mapNotNull { contact ->
            val last = vm.messages.lastOrNull { it.handle == contact.handle }
            if (last == null) null else contact to last
        }
        .sortedByDescending { it.second.time }

    if (conversations.isEmpty()) {
        EmptyState(
            icon = Icons.Outlined.ChatBubbleOutline,
            title = "Todavía no hay chats",
            text = "Tocá + y poné el ID de alguien para empezar a escribirle.",
        )
    } else {
        LazyColumn(Modifier.fillMaxSize()) {
            items(conversations, key = { it.first.handle }) { (contact, last) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { vm.go(Route.Chat(contact.handle)) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(contact.name, contact.handle, 52.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = contact.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (last.mine) "Vos: ${last.text}" else last.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatListTime(last.time),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContactsTab(vm: AppViewModel) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.go(Route.AddContact) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.PersonAdd,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "Añadir contacto con su ID",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            HorizontalDivider()
        }

        if (vm.contacts.isEmpty()) {
            item {
                Text(
                    text = "Acá van a aparecer las personas que agregues.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                )
            }
        }

        items(vm.contacts.toList(), key = { it.handle }) { contact ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.go(Route.Chat(contact.handle)) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(contact.name, contact.handle, 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = contact.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = TrixieId.format(contact.handle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (contact.blocked) {
                    Text(
                        text = "Bloqueado",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileTab(vm: AppViewModel) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Avatar(vm.nickname, "me", 112.dp, image = vm.avatar)
        Spacer(Modifier.height(16.dp))
        Text(
            text = vm.nickname,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(24.dp))
        IdCard(vm.displayId)
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { shareId(context, vm.displayId) },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Share,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("Compartir ID")
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Con tu ID alcanza para que te escriban: no hace falta número de teléfono ni cuenta.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
