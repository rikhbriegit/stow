package id.rikh.stow

import android.content.Intent
import android.graphics.Color as AColor
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private lateinit var app: AppState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
        )
        Cloud.init(this)
        app = Holder.get(this)
        watchNetwork()
        setContent { StowApp(app) }
        app.refreshModel(download = true)
        if (savedInstanceState == null) handleShare(intent)
        if (intent?.getBooleanExtra(Checker.OPEN_SETTINGS, false) == true) app.tab = Tab.PEOPLE
    }

    override fun onResume() {
        super.onResume()
        // a returning owner may have approvals to give, or keys may have arrived for files waiting here
        app.scope.launch { app.syncPeople() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(Checker.OPEN_SETTINGS, false)) { app.toTabs(Tab.PEOPLE) }
        handleShare(intent)
    }

    /** "Share to Stow" from another app: a photo, a PDF or plain text. */
    private fun handleShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) { intent.data?.let { app.importUri(it, intent.type ?: "") }; return }
        if (intent?.action != Intent.ACTION_SEND) return
        val type = intent.type ?: ""
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
        when {
            uri != null -> app.importUri(uri, type)
            type.startsWith("text/") -> intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { app.ingestText(it) }
        }
    }

    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val n = when {
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> Net.OFFLINE
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Net.WIFI
                    else -> Net.CELLULAR
                }
                runOnUiThread { app.onNetwork(n) }
            }

            override fun onLost(network: Network) {
                runOnUiThread { app.onNetwork(Net.OFFLINE) }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }.onSuccess { netCallback = cb }
    }

    override fun onDestroy() {
        netCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        super.onDestroy()
    }
}

/** Keeps state across activity recreation. */
object Holder {
    private var state: AppState? = null
    fun get(activity: ComponentActivity): AppState = of(activity.applicationContext)
    @Synchronized fun of(context: android.content.Context): AppState = state ?: AppState(context.applicationContext).also { state = it }
}

@Composable
fun StowTheme(content: @Composable () -> Unit) {
    val t = Typography()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Sx.Mint, onPrimary = Sx.Ink,
            surface = Sx.Deep, onSurface = Sx.Paper,
            surfaceContainer = Sx.Deep, surfaceContainerHigh = Sx.Deep, surfaceContainerHighest = Sx.Tide,
            onSurfaceVariant = Sx.Dim, background = Sx.Ink, onBackground = Sx.Paper,
        ),
        typography = Typography(
            displayLarge = t.displayLarge.copy(fontFamily = Jakarta), displayMedium = t.displayMedium.copy(fontFamily = Jakarta),
            displaySmall = t.displaySmall.copy(fontFamily = Jakarta), headlineLarge = t.headlineLarge.copy(fontFamily = Jakarta),
            headlineMedium = t.headlineMedium.copy(fontFamily = Jakarta), headlineSmall = t.headlineSmall.copy(fontFamily = Jakarta),
            titleLarge = t.titleLarge.copy(fontFamily = Jakarta), titleMedium = t.titleMedium.copy(fontFamily = Jakarta),
            titleSmall = t.titleSmall.copy(fontFamily = Jakarta), bodyLarge = t.bodyLarge.copy(fontFamily = Jakarta),
            bodyMedium = t.bodyMedium.copy(fontFamily = Jakarta), bodySmall = t.bodySmall.copy(fontFamily = Jakarta),
            labelLarge = t.labelLarge.copy(fontFamily = Jakarta), labelMedium = t.labelMedium.copy(fontFamily = Jakarta),
            labelSmall = t.labelSmall.copy(fontFamily = Jakarta),
        ),
        content = content,
    )
}

@Composable
fun StowApp(app: AppState) {
    StowTheme {
        AppBackground {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val route = app.backStack.last()
                BackHandler(enabled = app.backStack.size > 1 || app.tab != Tab.HOME) {
                    if (route == Route.Review) app.discardDraft() else app.back()
                }
                when (route) {
                    Route.Tabs -> TabsScreen(app)
                    Route.Capture -> CaptureScreen(app)
                    Route.Review -> ReviewScreen(app)
                    is Route.Detail -> {
                        val d = app.store.docs.firstOrNull { it.id == route.id }
                        if (d == null) TabsScreen(app) else DetailScreen(app, d, route.page)
                    }
                    is Route.Person -> PersonScreen(app, route.email)
                    is Route.Folder -> FolderScreen(app, route.id)
                    is Route.LibraryItem -> {
                        val e = Library.get(route.uri)
                        if (e == null) TabsScreen(app) else LibraryItemScreen(app, e, route.page)
                    }
                }
            }
        }
    }
}
