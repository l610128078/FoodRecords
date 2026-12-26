package lying.fengfeng.foodrecords

import Statistic
import StatisticPermissionState
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.doyaaaaaken.kotlincsv.dsl.csvReader
import com.github.doyaaaaaken.kotlincsv.dsl.csvWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lying.fengfeng.foodrecords.backup.ExportActivityResultContract
import lying.fengfeng.foodrecords.backup.ImportActivityResultContract
import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.repository.AppRepo
import lying.fengfeng.foodrecords.ui.FoodRecordsApp
import lying.fengfeng.foodrecords.ui.FoodRecordsAppViewModel
import lying.fengfeng.foodrecords.utils.Base64Util
import lying.fengfeng.foodrecords.sync.InventoryScope
import lying.fengfeng.foodrecords.sync.FamilySync
import lying.fengfeng.foodrecords.sync.validId
import java.util.UUID
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    lateinit var exportLauncher: ActivityResultLauncher<String>
    lateinit var importLauncher: ActivityResultLauncher<String>
    private lateinit var appViewModel: FoodRecordsAppViewModel
    private var csvImportScope: InventoryScope? = null
    private var csvExportScope: InventoryScope? = null

    fun launchInventoryImport() {
        csvImportScope = AppRepo.inventoryScope()
        importLauncher.launch("")
    }
    fun launchInventoryExport() {
        csvExportScope = AppRepo.inventoryScope()
        exportLauncher.launch("")
    }

    override fun onResume() {
        super.onResume()
        lying.fengfeng.foodrecords.notification.ReminderScheduler.catchUp(this)
        FamilySync.request()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installSplashScreen()
        enableEdgeToEdge()
        setContent {
            appViewModel = viewModel()
            FoodRecordsApp()
        }

        exportLauncher = registerForActivityResult(ExportActivityResultContract()) { contentUriStr ->
            val inventory = csvExportScope
            csvExportScope = null
            if (contentUriStr == "Empty" || inventory == null || inventory.generation != FamilySync.scope.value) {
                return@registerForActivityResult
            }

            lifecycleScope.launch {
                val descriptor = contentResolver.openFileDescriptor(contentUriStr.toUri(), "w")
                val foodInfoList = try { withContext(Dispatchers.IO) {
                    AppRepo.getAllFoodInfo(inventory).map { foodInfo ->
                        listOf(
                            foodInfo.uuid,
                            foodInfo.foodName,
                            foodInfo.foodType,
                            foodInfo.productionDate,
                            foodInfo.shelfLife,
                            foodInfo.expirationDate,
                            foodInfo.tips,
                            foodInfo.amount,
                            Base64Util.fileToBase64(AppRepo.getPicturePath(foodInfo.uuid, inventory))
                            )
                    }
                } } catch (e: IllegalStateException) {
                    descriptor?.close()
                    Toast.makeText(this@MainActivity, R.string.family_csv_failed, Toast.LENGTH_LONG).show()
                    return@launch
                }
                try {
                    val outputStream = FileOutputStream(descriptor?.fileDescriptor)
                    val writer = csvWriter {
                        charset = "GBK"
                        lineTerminator = "\n"
                    }
                    writer.open(outputStream) {
                        writeRows(foodInfoList)
                    }
                } catch (e: FileNotFoundException) {
                    e.printStackTrace()
                } catch (e: IOException) {
                    e.printStackTrace()
                } finally {
                    descriptor?.close()
                }
            }
        }

        importLauncher = registerForActivityResult(ImportActivityResultContract()) { contentUriStr ->
            val inventory = csvImportScope
            csvImportScope = null
            if (contentUriStr == "Empty" || inventory == null || inventory.generation != FamilySync.scope.value) {
                return@registerForActivityResult
            }

            lifecycleScope.launch {
                val descriptor = contentResolver.openFileDescriptor(contentUriStr.toUri(), "r")
                try {
                    val inputStream = FileInputStream(descriptor?.fileDescriptor)
                    var lineList: List<List<String>> = listOf()
                    val foodInfoList = mutableListOf<FoodInfo>()
                    val reader = csvReader {
                        charset = "GBK"
                    }
                    reader.open(inputStream) {
                        lineList = try {
                            readAllAsSequence().toList()
                        } catch (e: Exception) {
                            e.printStackTrace()
                            listOf()
                        }
                    }

                    withContext(Dispatchers.IO) {
                        for (line in lineList) {
                            require(line.size >= 9 && validId(line[0]))
                            // Cloud CSV import is a copy, never an overwrite of server records.
                            val id = if (inventory.family != null) UUID.randomUUID().toString() else line[0]
                            FoodInfo(
                                uuid = id,
                                foodName = line[1],
                                foodType = line[2],
                                productionDate = line[3],
                                shelfLife = line[4],
                                expirationDate = line[5],
                                tips = line[6],
                                amount = line[7].toInt()
                            ).also {
                                foodInfoList.add(it)
                                AppRepo.addFoodInfo(it, inventory)
                            }
                            if (line[8].isNotBlank()) Base64Util.base64ToFile(line[8], AppRepo.getPicturePath(id, inventory))
                        }
                    }

                    Toast.makeText(this@MainActivity, "+${lineList.size}", Toast.LENGTH_SHORT).show()

                } catch (e: FileNotFoundException) {
                    e.printStackTrace()
                } catch (e: IOException) {
                    Toast.makeText(this@MainActivity, R.string.family_csv_failed, Toast.LENGTH_LONG).show()
                } catch (e: IllegalArgumentException) {
                    Toast.makeText(this@MainActivity, R.string.family_csv_failed, Toast.LENGTH_LONG).show()
                } catch (e: IllegalStateException) {
                    Toast.makeText(this@MainActivity, R.string.family_csv_failed, Toast.LENGTH_LONG).show()
                } finally {
                    descriptor?.close()
                }
            }
        }

        lifecycleScope.launch {
            val canPhoneHome = if ( AppRepo.getPhoneHomePermissionState() == StatisticPermissionState.ALLOWED.ordinal) true else false
            if ((!BuildConfig.DEBUG) && canPhoneHome) {
                val uuid = AppRepo.getOrCreateUuid()
                val openTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
                try {
                    Statistic.uploadOpenData(uuid, openTime)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }
}