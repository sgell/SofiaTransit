package bg.sofiatransit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import bg.sofiatransit.ui.AppRoot
import bg.sofiatransit.ui.SofiaTransitTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as App).repository
        setContent {
            SofiaTransitTheme {
                AppRoot(repo)
            }
        }
    }
}
