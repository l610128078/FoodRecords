// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import lying.fengfeng.foodrecords.notification.ScreenOnReceiver
import lying.fengfeng.foodrecords.notification.ReminderScheduler
import androidx.core.content.ContextCompat
import lying.fengfeng.foodrecords.repository.AppRepo
import lying.fengfeng.foodrecords.sync.FamilySync
import lying.fengfeng.foodrecords.catalog.FoodCatalogRepository


class FoodRecordsApplication: Application() {
    override fun onCreate() {
        super.onCreate()
        AppRepo.init(this)
        FamilySync.initialize(this)
        FoodCatalogRepository.bindOriginProvider { FamilySync.view.value.origin.takeIf { it.isNotBlank() } }

        val screenOnReceiver = ScreenOnReceiver()
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
        ContextCompat.registerReceiver(this, screenOnReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (AppRepo.isNotificationEnabled()) ReminderScheduler.schedule(this)
    }
}
