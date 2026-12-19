package app.trixie.chat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TrixieTheme {
                Surface(Modifier.fillMaxSize()) {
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
