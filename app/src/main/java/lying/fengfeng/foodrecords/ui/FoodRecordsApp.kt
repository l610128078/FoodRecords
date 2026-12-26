// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import lying.fengfeng.foodrecords.sync.FamilySync
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lying.fengfeng.foodrecords.receipt.ReceiptImportDialog
import lying.fengfeng.foodrecords.repository.AppRepo
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.rememberNavController
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.ui.components.FoodRecordsBottomBar
import lying.fengfeng.foodrecords.ui.components.FoodRecordsTopBar
import lying.fengfeng.foodrecords.ui.components.SearchBottomSheet
import lying.fengfeng.foodrecords.ui.components.insertionDialog.InsertionDialog
import lying.fengfeng.foodrecords.ui.theme.FoodRecordsTheme
import lying.fengfeng.foodrecords.utils.EffectUtil

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoodRecordsApp() {

    val appViewModel: FoodRecordsAppViewModel = viewModel()

    var showDialog by remember { appViewModel.isDialogShown }
    var showSearchDialog by remember { appViewModel.isSearchDialogShown }

    val context = LocalContext.current
    val generation by FamilySync.scope.collectAsState()
    val syncView by FamilySync.view.collectAsState()
    val loaded = appViewModel.renderedGeneration.value == generation
    val ready = loaded && !appViewModel.inventoryLoadFailed.value
    val mutationFailed = stringResource(R.string.family_write_failed)
    val cacheError = stringResource(R.string.family_cache_error)
    LaunchedEffect(appViewModel.inventoryLoadFailed.value) {
        if (appViewModel.inventoryLoadFailed.value) android.widget.Toast.makeText(context, cacheError, android.widget.Toast.LENGTH_LONG).show()
    }
    LaunchedEffect(appViewModel.mutationError.value) {
        if (appViewModel.mutationError.value) {
            appViewModel.mutationError.value = false
            // handled below once SnackbarHostState exists
            android.widget.Toast.makeText(context, mutationFailed, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    val screenParams by remember { mutableStateOf(ScreenParams()) }
    val snackBarHostState = remember { SnackbarHostState() }

    val widthPixels = LocalContext.current.resources.displayMetrics.widthPixels
    val dpi = LocalContext.current.resources.displayMetrics.densityDpi
    val widthDp = widthPixels / (dpi / 160f)
    screenParams.widthDp = widthDp.dp
    val baseColumnNum = if (widthDp > 600) 3 else 2
    screenParams.listColumnNum = if (appViewModel.isExtraColumnLayout.value) baseColumnNum + 1 else baseColumnNum
    screenParams.insertDialogWidthPercent = if (widthDp > 600) 0.6f else 1f
    val themeOption by remember{ appViewModel.themeOption }

    FoodRecordsTheme(
        themeOption = themeOption
    ) {
        key(generation) {
        var receiptGeneration by rememberSaveable { mutableStateOf<String?>(null) }
        val receiptInventory = remember(receiptGeneration) { AppRepo.inventoryScope().takeIf { it.generation == receiptGeneration } }
        val navController = rememberNavController()
        CompositionLocalProvider(LocalScreenParams provides screenParams, LocalActivityContext provides context) {
            Scaffold(
                snackbarHost = {
                    SnackbarHost(hostState = snackBarHostState)
                },
                topBar = {
                    FoodRecordsTopBar(syncView.member?.familyName ?: context.getString(R.string.app_name),
                        inventoryActionsEnabled = ready, receiptOnClick = {
                            if (ready) receiptGeneration = AppRepo.inventoryScope().generation
                        })
                },
                bottomBar = {
                    if (loaded) FoodRecordsBottomBar(
                        navController = navController,
                        fabOnClick = {
                            if (ready) showDialog = true
                            EffectUtil.playSoundEffect(context)
                            EffectUtil.playVibrationEffect(context)
                        },
                        searchFabOnClick = {
                            if (ready) showSearchDialog = true
                        }
                    )
                }
            ) { paddingValues ->
                if (!loaded) {
                    Box(Modifier.padding(paddingValues).fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.family_loading))
                    }
                } else {
                FoodRecordsNavHost(
                    navController = navController,
                    snackBarHostState = snackBarHostState,
                    modifier = Modifier
                        .padding(paddingValues)
                        .fillMaxSize()
                )

                if (showDialog) {
                    InsertionDialog(
                        shelfLifeList = appViewModel.shelfLifeList,
                        foodTypeList = appViewModel.foodTypeList,
                        onDismiss = {
                            showDialog = false
                        },
                        onFoodInfoCreated = { food, expected, inventory ->
                            appViewModel.saveDialogFood(food, expected, inventory)
                        }
                    )
                }

                if (receiptInventory != null && receiptInventory.generation == generation) {
                    ReceiptImportDialog(
                        onDismiss = { receiptGeneration = null },
                        sharedInventory = receiptInventory.family != null,
                        saveEntries = { entries, sharedConsent ->
                            // Save atomically through the repository, not individual optimistic UI inserts.
                            withContext(Dispatchers.IO) { AppRepo.importReceipt(entries, receiptInventory, sharedConsent) }
                        }
                    )
                }

                if (showSearchDialog) {
                    SearchBottomSheet(
                        onDismiss = {
                            showSearchDialog = false
                        },
                        onSearchFilterChange = { newFilterStr ->
                            appViewModel.filterStr.value = newFilterStr
                        },
                        snackBarHostState = snackBarHostState
                    )
                }
            }
        }
    }
}

    }
}

val LocalScreenParams = compositionLocalOf<ScreenParams> {
    error("No LocalScreenParams provided")
}

val LocalActivityContext = compositionLocalOf<Context> {
    error("No ActivityContext provided")
}