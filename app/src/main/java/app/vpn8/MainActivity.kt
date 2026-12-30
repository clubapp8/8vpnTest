package app.vpn8

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.fillMaxSize
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(LocaleHelper.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val s by SettingsStore.flow.collectAsStateWithLifecycle()
            val dark = isDark(s)
            DisposableEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(transparent, transparent) { dark },
                    navigationBarStyle = SystemBarStyle.auto(transparent, transparent) { dark }
                )
                onDispose { }
            }
            AppTheme(s, dark) { Root(onLanguageChanged = { recreate() }) }
        }
    }

    // The route or the Lantern account may have changed while disconnected: nothing else redraws the widgets then.
    override fun onStop() {
        super.onStop()
        VpnWidget.refresh(this)
    }
}

@Composable
private fun Root(onLanguageChanged: () -> Unit) {
    val ctx = LocalContext.current
    var screen by rememberSaveable { mutableIntStateOf(HOME) }
    // Where the Logs screen returns to: Settings when it was opened from there, otherwise Home.
    var logsBack by rememberSaveable { mutableIntStateOf(HOME) }
    // Where the Firefox account screen returns to: Settings when it was opened from there, otherwise Home.
    var fxBack by rememberSaveable { mutableIntStateOf(HOME) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    BackHandler(enabled = screen != HOME) {
        screen = if (screen == SPLIT || screen == ABOUT) SETTINGS else if (screen == LOGS) logsBack else if (screen == FXACCOUNT) fxBack else HOME
    }

    val glow = LocalExtra.current.a
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(glow.copy(alpha = 0.10f), Color.Transparent), endY = 900f)
            )
        ) {
            AnimatedContent(
                targetState = screen,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) },
                label = "nav"
            ) { sc ->
                when (sc) {
                    HOME -> HomeScreen(
                        openSettings = { screen = SETTINGS }, openLogs = { logsBack = HOME; screen = LOGS },
                        openFxAccount = { fxBack = HOME; screen = FXACCOUNT }
                    )
                    SETTINGS -> SettingsScreen(
                        back = { screen = HOME }, openLogs = { logsBack = SETTINGS; screen = LOGS }, openAbout = { screen = ABOUT },
                        openSplit = { screen = SPLIT }, openFxAccount = { fxBack = SETTINGS; screen = FXACCOUNT },
                        onLanguageChanged = onLanguageChanged
                    )
                    LOGS -> LogsScreen(back = { screen = logsBack })
                    ABOUT -> AboutScreen(back = { screen = SETTINGS })
                    SPLIT -> SplitScreen(back = { screen = SETTINGS })
                    FXACCOUNT -> FxAccountScreen(back = { screen = fxBack })
                }
            }
        }
    }
}

private const val HOME = 0
private const val SETTINGS = 1
private const val LOGS = 2
private const val ABOUT = 3
private const val SPLIT = 4
private const val FXACCOUNT = 5
