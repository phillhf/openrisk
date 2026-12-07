package io.github.phillhf.openrisk

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Etwa alle 15 Minuten: neue Warnungen (NINA, KATWARN …) ab der gewählten Stufe als Benachrichtigung melden. */
class WarnWorker(private val ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val prefs = ctx.getSharedPreferences("openrisk", 0)
        if (!prefs.getBoolean("notify", false)) return Result.success()
        return try {
            val min = prefs.getInt("notifyMin", 3)
            val list = Sources.ninaEvents()
            val seen = prefs.getStringSet("seen", emptySet())!!.toMutableSet()
            val first = !prefs.contains("seen")
            for (e in list) {
                if (e.id in seen) continue
                seen += e.id
                if (!first && e.sev >= min) show(e)
            }
            prefs.edit().putStringSet("seen", list.map { it.id }.toSet()).apply()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    private fun show(e: Ev) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Warnungen", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(e.id.hashCode(), NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(e.title).setContentText(e.source).setContentIntent(open).setAutoCancel(true).build())
    }

    companion object {
        const val CHANNEL = "warnungen"

        fun schedule(ctx: Context, on: Boolean) {
            val wm = WorkManager.getInstance(ctx)
            if (!on) { wm.cancelUniqueWork("warnungen"); return }
            wm.enqueueUniquePeriodicWork("warnungen", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<WarnWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }
}
