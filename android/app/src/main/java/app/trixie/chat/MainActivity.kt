package app.trixie.chat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TrixieTheme {
                Surface(Modifier.fillMaxSize()) {
                    val fatal = vm.fatalError
                    if (fatal != null) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .safeDrawingPadding()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = fatal,
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        when (val route = vm.route) {
                            Route.Permissions -> PermissionScreen(onDone = { vm.go(Route.Profile) })
                            Route.Profile -> ProfileScreen(vm, onFinish = { vm.go(Route.Home) })
                            Route.Home -> HomeScreen(vm)
                            Route.AddContact -> AddContactScreen(vm)
                            is Route.Chat -> ChatScreen(vm, route.handle)
                        }
                    }
                }
            }
        }
    }

    // Mientras la app está a la vista se sincroniza con el buzón
    override fun onStart() {
        super.onStart()
        vm.startSync()
    }

    override fun onStop() {
        vm.stopSync()
        super.onStop()
    }
}
