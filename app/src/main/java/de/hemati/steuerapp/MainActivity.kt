package de.hemati.steuerapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import de.hemati.steuerapp.ui.navigation.AppNavGraph
import de.hemati.steuerapp.ui.theme.SteuerAppTheme

/**
 * Single-activity host. All UI lives in Compose; navigation is handled by
 * [AppNavGraph] inside the app theme.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SteuerAppTheme {
                AppNavGraph()
            }
        }
    }
}
