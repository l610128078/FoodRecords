// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lying.fengfeng.foodrecords.MainActivity
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.repository.AppRepo
import lying.fengfeng.foodrecords.sync.FamilySync
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

class ExpiryReminderWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            ReminderScheduler.check(applicationContext)
            Result.success()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.retry()
        }
    }
}

object ReminderScheduler {
    private const val PERIODIC = "expiry_reminder_periodic"
    private const val CATCH_UP = "expiry_reminder_catch_up"
    private const val CHANNEL_ID = "food_expiry_channel"

    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ExpiryReminderWorker>(1, TimeUnit.HOURS).build())
        catchUp(context)
    }

    fun catchUp(context: Context) {
        if (!AppRepo.isNotificationEnabled() ||
            !ExpiryReminderPolicy.shouldCheck(ZonedDateTime.now())) return
        WorkManager.getInstance(context).enqueueUniqueWork(CATCH_UP, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ExpiryReminderWorker>().build())
    }

    /**
     * Called only after a durable inventory write. APPEND_OR_REPLACE preserves
     * an additional check when an earlier catch-up is already reading inventory.
     */
    fun inventoryChanged(context: Context) {
        if (!AppRepo.isNotificationEnabled() ||
            !ExpiryReminderPolicy.shouldCheck(ZonedDateTime.now())) return
        WorkManager.getInstance(context).enqueueUniqueWork(CATCH_UP, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<ExpiryReminderWorker>().build())
    }

    @Synchronized
    fun cancel(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC)
        wm.cancelUniqueWork(CATCH_UP)
        NotificationManagerCompat.from(context).cancel(1)
    }

    @Synchronized
    fun check(context: Context) {
        val now = ZonedDateTime.now()
        val day = now.toLocalDate().toString()
        val manager = NotificationManagerCompat.from(context)
        if (!AppRepo.isNotificationEnabled() || !manager.areNotificationsEnabled() ||
            !ExpiryReminderPolicy.shouldCheck(now)) return

        val limit = AppRepo.getDaysBeforeNotification().coerceAtLeast(0)
        var near = 0
        var expired = 0
        val eligibleKeys = mutableSetOf<String>()
        val inventory = AppRepo.inventoryScope()
        AppRepo.getAllFoodInfo(inventory).filter { it.amount > 0 }.forEach { food ->
            val days = ExpiryReminderPolicy.daysUntilExpiry(food.productionDate, food.shelfLife,
                food.expirationDate, now.toLocalDate(), now.zone) ?: return@forEach
            if (days < 0) {
                expired++
                eligibleKeys.add(food.uuid)
            } else if (days <= limit) {
                near++
                eligibleKeys.add(food.uuid)
            }
        }
        val notifiedKeys = AppRepo.getNotifiedExpiryKeys(day, inventory)
        if (ExpiryReminderPolicy.newKeys(eligibleKeys, notifiedKeys).isNotEmpty() &&
            AppRepo.isNotificationEnabled()) {
            val systemManager = context.getSystemService(NotificationManager::class.java)
            systemManager.createNotificationChannel(NotificationChannel(CHANNEL_ID,
                context.getString(R.string.notification_option), NotificationManager.IMPORTANCE_DEFAULT))
            if (systemManager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) return
            val pending = PendingIntent.getActivity(context, 0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val text = context.getString(R.string.reminder_summary, near, expired)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.app_logo)
                .setContentTitle(context.getString(R.string.reminder_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build()
            if (!manager.areNotificationsEnabled()) return
            try {
                FamilySync.access(inventory) {
                    manager.notify(1, notification)
                    AppRepo.setNotifiedExpiryKeys(day, notifiedKeys + eligibleKeys, inventory)
                }
            } catch (_: SecurityException) {
                return
            }
        }
    }
}
