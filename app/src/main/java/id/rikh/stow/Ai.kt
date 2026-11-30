package id.rikh.stow

import android.content.Context
import android.graphics.Bitmap
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.InferenceSource
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.ai
import com.google.firebase.ai.ondevice.FirebaseAIOnDevice
import com.google.firebase.ai.ondevice.OnDeviceModelStatus
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.debug.internal.StorageHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Firebase project settings.
 *
 * For now Stow borrows the Android app registration of the PillarGuard Firebase project, set up in code.
 * Before submitting, register the package id.rikh.stow as its own Android app in the Firebase console
 * and replace these three values (or add google-services.json and the google-services plugin).
 */
object FirebaseConfig {
    const val PROJECT_ID = "stow-75633"
    const val APPLICATION_ID = "1:97906250517:android:fe7ffbd138bb0405664f1c"
    const val API_KEY = "AIzaSyAnM3ed6MnIWRXmppuMgs7yh7hklCC26yM"
    const val SENDER_ID = "97906250517"
    const val STORAGE_BUCKET = "stow-75633.firebasestorage.app"
    /** OAuth "Web client" ID of the project (google-services.json, client_type 3). Empty until Google sign-in is set up. */
    const val WEB_CLIENT_ID = "97906250517-gl10ufpqqo5uhsbkgjm3e7cbgsibo154.apps.googleusercontent.com"
}

object Cloud {
    /** App Check debug token of this install. Cloud calls work once it is registered in the Firebase console. */
    var debugToken: String = ""
        private set

    fun init(context: Context) {
        val app = runCatching { FirebaseApp.getInstance() }.getOrElse {
            FirebaseApp.initializeApp(
                context.applicationContext,
                FirebaseOptions.Builder()
                    .setProjectId(FirebaseConfig.PROJECT_ID)
                    .setApplicationId(FirebaseConfig.APPLICATION_ID)
                    .setGcmSenderId(FirebaseConfig.SENDER_ID)
                    .setStorageBucket(FirebaseConfig.STORAGE_BUCKET)
                    .setApiKey(FirebaseConfig.API_KEY)
                    .build(),
            )
        }
        // Seed our own debug secret before App Check starts, so the app can show it on the Settings tab.
        runCatching {
            val store = StorageHelper(context.applicationContext, app.persistenceKey)
            val existing = store.retrieveDebugSecret()
            debugToken = if (existing.isNullOrBlank()) UUID.randomUUID().toString().also { store.saveDebugSecret(it) } else existing
        }
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
    }
}

/** Where a request may run. */
enum class Mode {
    /** Gemini Nano on the phone only. Nothing leaves the device. */
    LOCAL,

    /** Gemini Nano when it is available, otherwise Gemini in the cloud. Used only when the owner turned Cloud assist on. */
    LOCAL_THEN_CLOUD,

    /** Gemini in the cloud. Used only when the owner asks for it. */
    CLOUD,
}

data class Gen(val ok: Boolean, val text: String = "", val source: String = "", val millis: Long = 0, val error: String = "")

/** Every model call goes through Firebase AI Logic (hybrid inference). */
@OptIn(com.google.firebase.ai.type.PublicPreviewAPI::class)
object Brain {
    /** Cloud models to try, newest first. A name the backend no longer serves falls through to the next. */
    private val CLOUD_MODELS = listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash")

    @Volatile private var cloudModelIndex = 0

    private val ai by lazy { Firebase.ai(backend = GenerativeBackend.googleAI()) }

    private fun model(mode: Mode): GenerativeModel = when (mode) {
        Mode.CLOUD -> ai.generativeModel(
            modelName = CLOUD_MODELS[cloudModelIndex],
            generationConfig = generationConfig { temperature = 0.1f },
        )
        else -> ai.generativeModel(
            modelName = CLOUD_MODELS[cloudModelIndex],
            generationConfig = generationConfig { temperature = 0.1f },
            onDeviceConfig = OnDeviceConfig(
                if (mode == Mode.LOCAL) InferenceMode.ONLY_ON_DEVICE else InferenceMode.PREFER_ON_DEVICE, null, 0.1f,
            ),
        )
    }

    /** Returns a short status and whether the on-device model can answer right now. */
    suspend fun status(startDownload: Boolean): Pair<String, Boolean> = try {
        when (FirebaseAIOnDevice.checkStatus()) {
            OnDeviceModelStatus.AVAILABLE -> "Ready on this phone" to true
            OnDeviceModelStatus.DOWNLOADING -> "Downloading to this phone" to false
            OnDeviceModelStatus.DOWNLOADABLE -> {
                if (startDownload) CoroutineScope(Dispatchers.Main).launch { runCatching { FirebaseAIOnDevice.download().collect { } } }
                "Not downloaded yet (connect to Wi-Fi once)" to false
            }
            else -> "Not available on this phone" to false
        }
    } catch (e: Throwable) {
        "Not available: ${(e.message ?: e.javaClass.simpleName).take(120)}" to false
    }

    suspend fun generate(prompt: String, mode: Mode, image: Bitmap? = null): Gen {
        var last: Throwable? = null
        var waited = 0
        while (true) {
            try {
                val t0 = System.currentTimeMillis()
                // never wait forever: a request the cloud does not answer comes back as an error the owner can act on
                val limit = when (mode) { Mode.CLOUD -> 45_000L; Mode.LOCAL_THEN_CLOUD -> 60_000L; else -> 120_000L }
                val response = kotlinx.coroutines.withTimeoutOrNull(limit) {
                    if (image == null) model(mode).generateContent(prompt)
                    else model(mode).generateContent(content { image(image); text(prompt) })
                } ?: return Gen(false, error = if (mode == Mode.LOCAL) "The on-device model did not answer within ${limit / 1000} s."
                    else "Gemini in the cloud did not answer within ${limit / 1000} s. Check the connection, or that AI Logic and App Check are set up for this project.")
                val source = when (response.inferenceSource) {
                    InferenceSource.ON_DEVICE -> "on-device"
                    InferenceSource.IN_CLOUD -> "cloud"
                    else -> if (mode == Mode.CLOUD) "cloud" else "on-device"
                }
                val text = response.text ?: ""
                return if (text.isBlank()) Gen(false, error = "The model returned nothing") else Gen(true, text, source, System.currentTimeMillis() - t0)
            } catch (e: Throwable) {
                last = e
                val msg = (e.message ?: "").lowercase()
                val retired = "not found" in msg || "404" in msg || "is not supported" in msg
                if (mode != Mode.LOCAL && retired && cloudModelIndex < CLOUD_MODELS.lastIndex) { cloudModelIndex++; continue }
                // the cloud model is overloaded: move to the next, lighter model; on the last one wait and try again
                val busy = "high demand" in msg || "overloaded" in msg || "503" in msg || "unavailable" in msg || "429" in msg || "resource_exhausted" in msg
                if (mode != Mode.LOCAL && busy) {
                    if (cloudModelIndex < CLOUD_MODELS.lastIndex) { cloudModelIndex++; continue }
                    if (waited < 2) { waited++; kotlinx.coroutines.delay(3000L * waited); continue }
                }
                break
            }
        }
        return Gen(false, error = explain(last))
    }

    /** Plain words for the errors a user can actually meet; each cause keeps its own message. */
    fun explain(e: Throwable?): String {
        val m = e?.message ?: e?.javaClass?.simpleName ?: "Unknown error"
        val l = m.lowercase()
        return when {
            "high demand" in l || "overloaded" in l || "503" in l -> "Gemini in the cloud is busy right now (high demand). Stow tried the lighter models too; try again in a minute."
            "requires the" in l && "api" in l -> "Firebase AI Logic is not switched on for the project yet (console: AI Logic, Get started)."
            "app check" in l || "appcheck" in l || "attestation" in l -> "The cloud refused the request: App Check. Register this phone's debug token (Settings tab)."
            "unable to resolve host" in l || "unknownhost" in l || "timeout" in l || "failed to connect" in l -> "No connection to the cloud."
            "on-device" in l || "ondevice" in l || "aicore" in l || "unavailable" in l -> "The on-device model is not available right now."
            else -> m.take(160)
        }
    }
}
