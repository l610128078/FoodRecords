// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import lying.fengfeng.foodrecords.sync.FamilySync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.entities.FoodTypeInfo
import lying.fengfeng.foodrecords.entities.ShelfLifeInfo
import lying.fengfeng.foodrecords.repository.AppRepo
import lying.fengfeng.foodrecords.ui.theme.ThemeOptions
import lying.fengfeng.foodrecords.notification.ReminderScheduler

class FoodRecordsAppViewModel: ViewModel() {

    var isDialogShown: MutableState<Boolean> = mutableStateOf(false)
    var isSearchDialogShown: MutableState<Boolean> = mutableStateOf(false)

    var foodInfoList = mutableStateListOf<FoodInfo>()
    val renderedGeneration = mutableStateOf("")
    val inventoryLoadFailed = mutableStateOf(false)
    var foodTypeList = mutableStateListOf<FoodTypeInfo>()
    var shelfLifeList = mutableStateListOf<ShelfLifeInfo>()
    var isNotificationEnabled = mutableStateOf(false)
    var daysBeforeNotification = mutableIntStateOf(AppRepo.getDaysBeforeNotification())
    var dateFormat = mutableStateOf(AppRepo.getDateFormat())
    var themeOption = mutableStateOf(AppRepo.getThemeOption())

    var isNewUITried = mutableStateOf(AppRepo.isNewUITried())

    var isNewUI = mutableStateOf(AppRepo.isNewUI())

    var isExtraColumnLayout = mutableStateOf(AppRepo.isExtraColumnLayout())

    var filterStr: MutableState<String?> = mutableStateOf(null)

    init {
        viewModelScope.launch {
            var currentGeneration = FamilySync.scope.value
            combine(AppRepo.inventoryChanges, FamilySync.scope) { version, scope -> version to scope }.collectLatest { (_, generation) ->
                if (generation != currentGeneration) { foodInfoList.clear(); currentGeneration = generation; isDialogShown.value = false; isSearchDialogShown.value = false }
                val snapshot = try { withContext(Dispatchers.IO) { AppRepo.getAllFoodInfo() } } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    null
                }
                if (generation == FamilySync.scope.value) {
                    foodInfoList.clear()
                    if (snapshot != null) foodInfoList.addAll(snapshot)
                    inventoryLoadFailed.value = snapshot == null
                    renderedGeneration.value = generation
                }
            }
        }
        CoroutineScope(Dispatchers.Main).launch {
            foodTypeList.addAll(
                withContext(Dispatchers.IO) {
                    AppRepo.getAllTypeInfo()
                }
            )
            shelfLifeList.addAll(
                withContext(Dispatchers.IO) {
                    AppRepo.getAllShelfLifeInfo()
                }
            )
            isNotificationEnabled.value = AppRepo.isNotificationEnabled()
        }
    }

    private val writeDispatcher = Dispatchers.IO.limitedParallelism(1)
    val mutationError = mutableStateOf(false)

    fun addOrUpdateFoodInfo(foodInfo: FoodInfo, expected: FoodInfo? = null) = mutate { scope -> AppRepo.addFoodInfo(foodInfo, scope, expected) }

    internal suspend fun saveDialogFood(foodInfo: FoodInfo, expected: FoodInfo?,
                                        inventory: lying.fengfeng.foodrecords.sync.InventoryScope): Boolean =
        try {
            withContext(writeDispatcher) { AppRepo.addFoodInfo(foodInfo, inventory, expected) }
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            false
        }

    private fun mutate(block: (lying.fengfeng.foodrecords.sync.InventoryScope) -> Unit) {
        val scope = AppRepo.inventoryScope()
        viewModelScope.launch {
            try { withContext(writeDispatcher) { block(scope) } }
            catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                mutationError.value = true
            }
        }
    }

    fun addFoodTypeInfo(foodTypeInfo: FoodTypeInfo) {
        AppRepo.addTypeInfo(foodTypeInfo)
        foodTypeList.also {
            if (!it.contains(foodTypeInfo)) {
                it.add(foodTypeInfo)
            }
        }
    }

    fun addShelfLifeInfo(shelfLifeInfo: ShelfLifeInfo) {
        AppRepo.addShelfLifeInfo(shelfLifeInfo)
        shelfLifeList.also { list ->
            if (!list.contains(shelfLifeInfo)) {
                list.add(shelfLifeInfo)
                list.sortBy { it.life.toInt() }
            }
        }
    }

    fun removeFoodInfo(foodInfo: FoodInfo) = mutate { scope -> AppRepo.removeFoodInfo(foodInfo, scope) }

    fun changeFoodQuantity(foodInfo: FoodInfo, delta: Int) = mutate { scope -> AppRepo.changeQuantity(foodInfo, delta, scope) }

    fun removeFoodTypeInfo(foodTypeInfo: FoodTypeInfo) {
        foodTypeList.remove(foodTypeInfo)
        AppRepo.removeTypeInfo(foodTypeInfo)
    }

    fun removeShelfLifeInfo(shelfLifeInfo: ShelfLifeInfo) {
        shelfLifeList.remove(shelfLifeInfo)
        AppRepo.removeShelfLifeInfo(shelfLifeInfo)
    }

    fun updateFoodInfo(foodInfo: FoodInfo) = addOrUpdateFoodInfo(foodInfo)

    fun updateDaysBeforeNotification(days: Int) {
        daysBeforeNotification.value = days
        AppRepo.setDaysBeforeNotification(days)
    }

    fun enableNotification(context: Context) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Toast.makeText(context, context.getString(R.string.notification_permisson_failed), Toast.LENGTH_SHORT).show()
            return
        }
        setNotificationEnabled(true)
        ReminderScheduler.schedule(context.applicationContext)
    }

    fun updateDateFormat(dateFormat: String) {
        this.dateFormat.value = dateFormat
        AppRepo.setDateFormat(dateFormat)
    }

    fun disableNotification(context: Context) {
        setNotificationEnabled(false)
        ReminderScheduler.cancel(context.applicationContext)
    }

    fun setThemeOption(option: ThemeOptions) {
        themeOption.value = option
        AppRepo.setThemeOption(option)
    }

    fun setIsNewUI(isNewUI: Boolean) {
        this.isNewUI.value = isNewUI
        AppRepo.setIsNewUI(isNewUI)
    }

    fun setIsNewUITried(isNewUITried: Boolean) {
        this.isNewUITried.value = isNewUITried
        AppRepo.setNewUITried(isNewUITried)
    }

    fun setIsExtraColumnLayout(isExtraColumn: Boolean) {
        this.isExtraColumnLayout.value = isExtraColumn
        AppRepo.setIsExtraColumnLayout(isExtraColumn)
    }

    private fun setNotificationEnabled(boolean: Boolean) {
        isNotificationEnabled.value = boolean
        AppRepo.setNotificationEnabled(boolean)
    }
}