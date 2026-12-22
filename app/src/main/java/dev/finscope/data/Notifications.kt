package dev.finscope.data

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import dev.finscope.FinScopeApp
import dev.finscope.Edition
import dev.finscope.R
import dev.finscope.core.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

class BankListener: NotificationListenerService() {
    private val worker=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    override fun onDestroy() { worker.cancel(); super.onDestroy() }
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg=sbn?.packageName ?: return
        if (pkg !in knownBankApps) return
        worker.launch {
            try {
                val journal=(application as FinScopeApp).journal
                if(pkg !in journal.vault.initial().packages) return@launch
                val n=sbn.notification
                if(n.flags and Notification.FLAG_GROUP_SUMMARY!=0) return@launch
                val extras=n.extras
                val title=extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val message=(extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                    ?.toString().orEmpty()
                val body=listOf(title,message).distinct().joinToString("\n").trim()
                journal.handleNotice(pkg,sbn.postTime,sbn.key,body)
                AlertWork.soon(application)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Do not log notifications or financial content. */ }
        }
    }
}

class AlertWork(context: Context,params: WorkerParameters): CoroutineWorker(context,params) {
    companion object {
        const val CHANNEL="local"
        fun schedule(context: Context) {
            val recurring=PeriodicWorkRequestBuilder<AlertWork>(8,TimeUnit.HOURS)
                .setInitialDelay(1,TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("finscope-daily",ExistingPeriodicWorkPolicy.KEEP,recurring)
        }
        fun soon(context: Context) {
            val once=OneTimeWorkRequestBuilder<AlertWork>().setInitialDelay(5,TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("finscope-now",ExistingWorkPolicy.REPLACE,once)
        }
    }
    override suspend fun doWork(): Result=withContext(Dispatchers.IO) {
        val context=applicationContext
        val repo=(context as FinScopeApp).journal
        try {
            val device=repo.vault.initial()
            if (device.dataset!="personal") return@withContext Result.success()
            val b=repo.open()
            if (!Edition.lab && device.autoRates && b.data.accounts.isNotEmpty() && b.data.settings.rateUpdated!=repo.realDay) {
                try { repo.refreshRates(full=false) } catch (_:UserMessage) { }
            }
            if (b.data.settings.alerts.isBlank() || b.demo) return@withContext Result.success()
            if (Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                return@withContext Result.success()
            val manager=NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return@withContext Result.success()
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Финансовые напоминания",NotificationManager.IMPORTANCE_DEFAULT))
            val shown=repo.vault.delivered().toMutableSet()
            val ready=repo.current
            if (ready.demo) return@withContext Result.success()
            val prefs=ready.data.settings
            val app=context.getString(R.string.app_name)
            val intent=context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return@withContext Result.success()
            val open=PendingIntent.getActivity(context,9,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            fun basic()=NotificationCompat.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(open).setAutoCancel(true)
            val anonymous=basic().setContentTitle(app).setContentText("Откройте приложение, чтобы увидеть подробности").build()
            for (event in alerts(ready.forecast)) {
                val token=digest(event.id)
                if (shown.any { it.endsWith(token) }) continue
                val card=if (prefs.hideAmounts) anonymous else basic().setContentTitle(event.title).setContentText(event.text)
                    .setVisibility(if (prefs.showLockAmounts) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(anonymous).build()
                manager.notify(token.hashCode(),card)
                shown+="${ready.today}/$token"
            }
            repo.vault.mark(shown)
            Result.success()
        } catch(e: CancellationException) { throw e }
        catch (_: Exception) { if(runAttemptCount<2) Result.retry() else Result.failure() }
    }
}
