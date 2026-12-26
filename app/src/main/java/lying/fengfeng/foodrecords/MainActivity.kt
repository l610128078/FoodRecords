// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.doyaaaaaken.kotlincsv.dsl.csvWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lying.fengfeng.foodrecords.backup.CsvBackup
import lying.fengfeng.foodrecords.backup.ExportActivityResultContract
import lying.fengfeng.foodrecords.backup.ImportActivityResultContract
import lying.fengfeng.foodrecords.repository.AppRepo
import lying.fengfeng.foodrecords.ui.FoodRecordsApp
import lying.fengfeng.foodrecords.ui.FoodRecordsAppViewModel
import lying.fengfeng.foodrecords.utils.Base64Util
import lying.fengfeng.foodrecords.sync.InventoryScope
import lying.fengfeng.foodrecords.sync.FamilySync
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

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
            if (contentUriStr == "Empty" || inventory == null || inventory.generation != FamilySync.scope.value)
                return@registerForActivityResult
            lifecycleScope.launch {
                try {
                    val imported = withContext(Dispatchers.IO) {
                        val entries = contentResolver.openInputStream(contentUriStr.toUri())?.use { CsvBackup.read(it) }
                            ?: throw IOException("Cannot open backup")
                        AppRepo.importNewFoodBackup(entries, inventory)
                    }
                    Toast.makeText(this@MainActivity, getString(R.string.backup_import_success, imported.size),
                        Toast.LENGTH_LONG).show()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, getString(R.string.backup_import_failed),
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
