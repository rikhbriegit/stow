package id.rikh.stow

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Checks every 15 minutes or so, when online, for people waiting for approval (as sender) and for keys that
 * arrived (as recipient), and says so with a notification. No server code: Android decides the exact timing.
 */
object Checker {
    const val OPEN_SETTINGS = "open_settings"
    private const val CHANNEL = "people"

    fun schedule(c: Context) {
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(
            "people", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
        )
    }

    fun cancel(c: Context) = WorkManager.getInstance(c).cancelUniqueWork("people")

    fun canNotify(c: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun notify(c: Context, id: Int, title: String, text: String) {
        if (!canNotify(c)) return
        val nm = c.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Shared files", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(
            c, id, Intent(c, MainActivity::class.java).putExtra(OPEN_SETTINGS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(c).notify(id, n) }
    }

    /** Runs one check; tells the owner about new requests and about files that opened. */
    suspend fun run(c: Context) {
        Cloud.init(c)
        People.refresh()
        if (People.email.isBlank()) return
        val prefs = c.getSharedPreferences("stow", Context.MODE_PRIVATE)
        val told = prefs.getStringSet("toldAsks", emptySet())!!
        val app = Holder.of(c)
        History.load(c)
        val note = People.sync(c) { f, key -> Transfer.lastImport = null; Transfer.openWithKey(c, app.store, f, key).also { app.recordImport(f.nameWithoutExtension) } }
        val fresh = People.asks.filter { it.docId !in told }
        fresh.forEachIndexed { i, a ->
            notify(c, 100 + i, "Waiting for your approval", "${a.from} joined Stow and wants to open ${a.title}. Tap to allow or decline.")
        }
        if (fresh.isNotEmpty()) prefs.edit().putStringSet("toldAsks", told + fresh.map { it.docId }).apply()
        if (note.contains("Added")) notify(c, 200, "A shared file opened", note)
        if (note.isNotBlank()) People.syncNote = note
    }
}

class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { Checker.run(applicationContext) }
        return Result.success()
    }
}
