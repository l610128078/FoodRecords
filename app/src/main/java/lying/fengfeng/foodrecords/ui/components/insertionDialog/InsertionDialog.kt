// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.ui.components.insertionDialog

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.MenuBook
import lying.fengfeng.foodrecords.ui.components.catalog.FoodCatalogSuggestionDialog
import androidx.compose.runtime.saveable.rememberSaveable
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import lying.fengfeng.foodrecords.repository.BarcodeCatalog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import lying.fengfeng.foodrecords.sync.InventoryScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ujizin.camposer.controller.camera.CameraController
import com.ujizin.camposer.session.rememberCameraSession
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.entities.FoodTypeInfo
import lying.fengfeng.foodrecords.entities.ShelfLifeInfo
import lying.fengfeng.foodrecords.repository.AppRepo
import lying.fengfeng.foodrecords.ui.LocalScreenParams
import lying.fengfeng.foodrecords.ui.components.insertionDialog.InsertionDialogViewModel.CameraStatus
import lying.fengfeng.foodrecords.ui.components.NumberPickerWithButtons
import lying.fengfeng.foodrecords.utils.DateUtil
import lying.fengfeng.foodrecords.utils.DateUtil.pickerDateWithFormat
import lying.fengfeng.foodrecords.utils.DateUtil.pickerTodayMillis
import lying.fengfeng.foodrecords.utils.EffectUtil
import java.io.File
import androidx.compose.ui.res.stringResource

/**
 * 添加食物记录的弹窗
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InsertionDialog(
    shelfLifeList: List<ShelfLifeInfo>,
    foodTypeList: List<FoodTypeInfo>,
    onDismiss: () -> Unit,
    onFoodInfoCreated: suspend (FoodInfo, FoodInfo?, InventoryScope) -> Boolean,
    existedFoodInfo: FoodInfo? = null
) {
    val context = LocalContext.current
    val originalEdit = remember(existedFoodInfo?.uuid) { existedFoodInfo?.copy() }
    val inventory = remember { AppRepo.inventoryScope() }
    val saveScope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }

    // viewModel's lifecycle is the same as this dialog
    // fill existed params or create a set of new params
    val dialogViewModel = remember(existedFoodInfo?.uuid) { InsertionDialogViewModel(existedFoodInfo) }
    var cameraStatus by remember { dialogViewModel.cameraStatus }

    var isExpireDate by remember { mutableStateOf(false) }

    var typeSelectionExpanded by remember { mutableStateOf(false) }

    var shelfLifeExpanded by remember { mutableStateOf(false) }

    val uuid by remember { dialogViewModel.uuid }
    var foodName by remember { dialogViewModel.foodName }
    var productionDate by remember { dialogViewModel.productionDate }
    var expirationDate by remember { dialogViewModel.expirationDate }
    var foodType by remember { dialogViewModel.foodType }
    var shelfLife by remember { dialogViewModel.shelfLife }
    var amount by remember { dialogViewModel.amount }
    var tips by remember { dialogViewModel.tips }
    var barcodeKey by rememberSaveable { mutableStateOf<String?>(null) }
    var catalogShown by rememberSaveable { mutableStateOf(false) }
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val key = BarcodeCatalog.productKey(result.formatName, result.contents)
        if (key != null) {
            barcodeKey = key
            val knownName = BarcodeCatalog.lookup(context, key)
            if (knownName != null) {
                foodName = knownName
            } else {
                Toast.makeText(context, context.getString(R.string.barcode_unknown), Toast.LENGTH_LONG).show()
            }
        } else if (result.contents != null) {
            Toast.makeText(context, context.getString(R.string.barcode_unsupported), Toast.LENGTH_SHORT).show()
        }
    }

    val datePickerState = rememberDatePickerState(pickerTodayMillis())
    var openDialog by remember { mutableStateOf(false) }
    var tipsInputShown by remember { mutableStateOf(false) }

    val focusRequester = remember { FocusRequester() }
    val controller = remember { CameraController() }
    val cameraSession = rememberCameraSession(controller)
    val mutableCameraStatus = dialogViewModel.cameraStatus
    CompositionLocalProvider(LocalUUID provides uuid) {

        Dialog(
            onDismissRequest = {
                if (!saving) {
                    cameraStatus = CameraStatus.IDLE
                    onDismiss.invoke()
                }
            },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnClickOutside = false
            ),
        ) {
            var isNameInputError by remember { mutableStateOf(false) }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    elevation = CardDefaults.cardElevation(4.dp),
                    modifier = Modifier
                        .padding(12.dp)
                        .fillMaxWidth(LocalScreenParams.current.insertDialogWidthPercent)
                        .aspectRatio(
                            1f / 1.15f
                        )

                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (existedFoodInfo == null) stringResource(R.string.title_add_new) else stringResource(R.string.edit),
                            modifier = Modifier.weight(1f).wrapContentHeight(),
                            style = TextStyle(fontSize = 36.sp, fontWeight = FontWeight.Bold)
                        )
                        TextButton(
                            enabled = cameraStatus != CameraStatus.PREVIEWING,
                            onClick = { catalogShown = true }
                        ) {
                            Icon(Icons.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.catalog_short_title))
                        }
                    }
                    if (catalogShown) {
                        FoodCatalogSuggestionDialog(
                            query = foodName,
                            onDismiss = { catalogShown = false },
                            allowApply = !isExpireDate && expirationDate.isBlank() && productionDate.isNotBlank(),
                            startDateDisplay = productionDate,
                            onSelectedReference = { entry ->
                                // A printed expiry is authoritative; a reference only adjusts the
                                // duration field after explicit confirmation, never either date.
                                if (!isExpireDate && expirationDate.isBlank() && productionDate.isNotBlank()) {
                                    val reference = context.getString(
                                        R.string.catalog_reference_note, entry.name, entry.conditions,
                                        entry.temperature, entry.minDays, entry.maxDays,
                                        entry.referenceReminderDays, entry.evidenceUrl
                                    )
                                    // Keep visible provenance alongside existing user notes. Never
                                    // replace either date; explicitly chosen reference days only.
                                    val nextTips = if (tips.contains(reference)) tips
                                        else listOf(tips, reference).filter { it.isNotBlank() }.joinToString("\n")
                                    if (nextTips.length <= 4000) {
                                        if (foodName.isBlank()) foodName = entry.name
                                        shelfLife = entry.referenceReminderDays.toString()
                                        tips = nextTips
                                    } else {
                                        Toast.makeText(context, context.getString(R.string.catalog_notes_too_long),
                                            Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        )
                    }

                    Row {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(8.dp),
                            horizontalAlignment = Alignment.Start
                        ) {

                            // 名称
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                OutlinedTextField(
                                    value = foodName,
                                    onValueChange = { newName ->
                                        isNameInputError = newName.isNotEmpty() && newName.isBlank()
                                        foodName = newName
                                    },
                                    isError = isNameInputError,
                                    maxLines = 1,
                                    label = { Text(text = stringResource(R.string.title_name)) },
                                    trailingIcon = if (existedFoodInfo == null) {
                                        {
                                            IconButton(
                                                enabled = cameraStatus != CameraStatus.PREVIEWING,
                                                onClick = {
                                                    scanLauncher.launch(ScanOptions()
                                                        .setDesiredBarcodeFormats("EAN_13", "EAN_8", "UPC_A", "UPC_E")
                                                        .setPrompt(context.getString(R.string.barcode_prompt))
                                                        .setOrientationLocked(true)
                                                        .setBeepEnabled(false))
                                                }
                                            ) {
                                                Icon(Icons.Filled.QrCodeScanner,
                                                    contentDescription = stringResource(R.string.barcode_scan))
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester),
                                    keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Done)
                                )
                            }

                            LaunchedEffect(Unit) {
                                focusRequester.requestFocus()
                            }


                            Column(
                                modifier = Modifier.weight(0.6f)
                            ) {
                                // 切换生产日期和保质期
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                ) {

                                    Spacer(modifier = Modifier.weight(1f))
                                    Text(
                                        text = stringResource(R.string.title_production_date),
                                        fontSize = 10.sp
                                    )
                                    Spacer(modifier = Modifier.weight(1f))

                                    Switch(
                                        checked = isExpireDate,
                                        onCheckedChange = { isExpireDate = it },
                                        thumbContent = {
                                            Icon(
                                                imageVector = if (isExpireDate) Icons.Filled.DeleteForever else Icons.Filled.CalendarMonth,
                                                contentDescription = null,
                                                modifier = Modifier.size(SwitchDefaults.IconSize)
                                            )
                                        },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = MaterialTheme.colorScheme.primary,
                                            checkedTrackColor = Color.Transparent,
                                            checkedBorderColor = MaterialTheme.colorScheme.primary,
                                            uncheckedThumbColor = MaterialTheme.colorScheme.primary,
                                        )
                                    )

                                    Spacer(modifier = Modifier.weight(1f))
                                    Text(
                                        text = stringResource(R.string.title_expiration_date),
                                        fontSize = 10.sp
                                    )
                                    Spacer(modifier = Modifier.weight(1f))

                                }
                            }


                            // 生产日期
                            Box(
                                modifier = Modifier
                                    .weight(1f),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                OutlinedTextField(
                                    readOnly = true,
                                    value = if (isExpireDate) expirationDate else productionDate,
                                    maxLines = 1,
                                    onValueChange = { newValue ->
                                        if (isExpireDate) {
                                            expirationDate = newValue
                                        } else {
                                            productionDate = newValue
                                        }
                                    },
                                    label = {
                                        Icon(
                                            imageVector = if (isExpireDate) {
                                                Icons.Filled.DeleteForever
                                            } else {
                                                Icons.Filled.CalendarMonth
                                            }, contentDescription = null
                                        )
                                    },
                                    trailingIcon = {
                                        IconButton(onClick = {
                                            MainScope().launch {
                                                openDialog = true
                                            }
                                        }) {
                                            Icon(Icons.Filled.EditCalendar, null)
                                        }
                                    },
                                    colors = ExposedDropdownMenuDefaults.textFieldColors(),
                                    keyboardOptions = KeyboardOptions.Default.copy(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                )

                                if (openDialog) {
                                    DatePickerDialog(
                                        onDismissRequest = {
                                            openDialog = false
                                        },
                                        confirmButton = {
                                            TextButton(
                                                onClick = {
                                                    openDialog = false
                                                    datePickerState.selectedDateMillis?.also {
                                                        if (isExpireDate) {
                                                            expirationDate =
                                                                pickerDateWithFormat(
                                                                    it,
                                                                    AppRepo.getDateFormat()
                                                                )
                                                        } else {
                                                            productionDate =
                                                                pickerDateWithFormat(
                                                                    it,
                                                                    AppRepo.getDateFormat()
                                                                )
                                                        }
                                                    }
                                                },
                                            ) {
                                                Text(stringResource(R.string.ok))
                                            }
                                        },
                                        dismissButton = {
                                            TextButton(
                                                onClick = {
                                                    openDialog = false
                                                }
                                            ) {
                                                Text(stringResource(R.string.cancel))
                                            }
                                        },
                                        properties = DialogProperties(
                                            dismissOnClickOutside = false
                                        ),
                                    ) {

                                        DatePicker(
                                            state = datePickerState
                                        )
                                    }
                                }

                            }

                            // 保质期
                            ExposedDropdownMenuBox(
                                expanded = !isExpireDate && shelfLifeExpanded,
                                onExpandedChange = {
                                    if (!isExpireDate) shelfLifeExpanded = !shelfLifeExpanded
                                },
                                modifier = Modifier
                                    .weight(1f)
                            ) {
                                OutlinedTextField(
                                    enabled = !isExpireDate,
                                    readOnly = true,
                                    value = if (isExpireDate) {
                                        "####"
                                    } else {
                                        "$shelfLife ${stringResource(R.string.shelf_life_day)}"
                                    },
                                    maxLines = 1,
                                    onValueChange = { },
                                    label = { Text(text = stringResource(R.string.title_shelf_life)) },
                                    trailingIcon = {
                                        ExposedDropdownMenuDefaults.TrailingIcon(
                                            expanded = shelfLifeExpanded
                                        )
                                    },
                                    colors = ExposedDropdownMenuDefaults.textFieldColors(),
                                    modifier = Modifier
                                        .menuAnchor()
                                        .fillMaxWidth()
                                        .clickable(enabled = false) {
                                        }
                                )

                                DropdownMenu(
                                    expanded = shelfLifeExpanded,
                                    onDismissRequest = { shelfLifeExpanded = false },
                                    modifier = Modifier.exposedDropdownSize(),
                                ) {

                                    shelfLifeList.forEach { selectionOption ->
                                        DropdownMenuItem(
                                            onClick = {
                                                shelfLife = selectionOption.life
                                                shelfLifeExpanded = false
                                            },
                                            text = {
                                                Text(
                                                    text = "${selectionOption.life} ${
                                                        stringResource(
                                                            R.string.shelf_life_day
                                                        )
                                                    }"
                                                )
                                            }
                                        )
                                    }
                                }
                            }

                            // 分类
                            ExposedDropdownMenuBox(
                                expanded = typeSelectionExpanded,
                                onExpandedChange = {
                                    typeSelectionExpanded = !typeSelectionExpanded
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) {
                                OutlinedTextField(
                                    readOnly = true,
                                    value = foodType,
                                    maxLines = 1,
                                    onValueChange = { },
                                    label = { Text(text = stringResource(R.string.title_type)) },
                                    trailingIcon = {
                                        ExposedDropdownMenuDefaults.TrailingIcon(
                                            expanded = typeSelectionExpanded
                                        )
                                    },
                                    colors = ExposedDropdownMenuDefaults.textFieldColors(),
                                    modifier = Modifier
                                        .menuAnchor()
                                        .fillMaxWidth()
                                        .clickable(enabled = false) {
                                        }
                                )


                                DropdownMenu(
                                    expanded = typeSelectionExpanded,
                                    onDismissRequest = { typeSelectionExpanded = false },
                                    modifier = Modifier.exposedDropdownSize()

                                ) {

                                    foodTypeList.forEach { selectionOption ->
                                        DropdownMenuItem(
                                            onClick = {
                                                foodType = selectionOption.type
                                                typeSelectionExpanded = false
                                            },
                                            text = {
                                                Text(text = selectionOption.type)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(8.dp)
                                .padding(top = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {

                            OutlinedCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(3f / 4f)
                            ) {
                                FoodPreview(uuid, context, cameraSession, mutableCameraStatus)
                            }

                            NumberPickerWithButtons(
                                initialNumber = amount,
                                minNumber = 1,
                                modifier = Modifier.padding(2.dp),
                                onNumberChange = { newNumber ->
                                    amount = newNumber
                                }
                            )

                            IconButtonRow(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(vertical = 4.dp),
                                cameraStatus = cameraStatus,
                                controlsEnabled = !saving,
                                onChecked = {
                                    if (saving) return@IconButtonRow
                                    if (foodName.isEmpty() || foodName.isBlank()) {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.toast_enter_name),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@IconButtonRow
                                    }
                                    val foodInfo = FoodInfo(
                                        foodName = foodName,
                                        productionDate = DateUtil.validateDateFormat(productionDate),
                                        foodType = foodType,
                                        shelfLife = shelfLife,
                                        expirationDate = DateUtil.validateDateFormat(expirationDate),
                                        uuid = uuid,
                                        amount = amount,
                                        tips = tips
                                    )
                                    saving = true
                                    val code = barcodeKey
                                    saveScope.launch {
                                        try {
                                            if (onFoodInfoCreated(foodInfo, originalEdit, inventory)) {
                                                code?.let { BarcodeCatalog.remember(context, it, foodInfo.foodName) }
                                                EffectUtil.playVibrationEffect(context)
                                                onDismiss.invoke()
                                            } else Toast.makeText(context, R.string.family_write_failed, Toast.LENGTH_LONG).show()
                                        } finally { saving = false }
                                    }
                                },
                                onClosed = {
                                    if (!saving) {
                                        EffectUtil.playVibrationEffect(context)
                                        onDismiss.invoke()
                                    }
                                },
                                onCameraCaptured = {
                                    EffectUtil.playVibrationEffect(context)
                                    val file = File(AppRepo.getPicturePath(uuid, inventory))
                                    dialogViewModel.uuid.value = uuid
                                    cameraSession.controller.takePicture(file) {
                                        cameraStatus = CameraStatus.IMAGE_READY
                                    }
                                }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {

                    Spacer(modifier = Modifier.weight(1f))

                    IconButton(
                        onClick = {
                            tipsInputShown = true
                        },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Icon(
                            imageVector = if (tips.isEmpty()) Icons.Filled.Edit else Icons.Filled.EditNote,
                            contentDescription = null
                        )
                    }
                }

                AnimatedVisibility(visible = tipsInputShown) {
                    AlertDialog(
                        icon = {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = null
                            )
                        },
                        title = {
                            Text(text = stringResource(R.string.tips_title))
                        },
                        text = {
                            OutlinedTextField(
                                value = tips,
                                onValueChange = { tips = it },
                                modifier = Modifier.focusRequester(focusRequester)
                            )
                        },
                        onDismissRequest = {
                            tipsInputShown = false
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    tipsInputShown = false
                                }
                            ) {
                                Icon(imageVector = Icons.Filled.Check, contentDescription = null)
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    tips = ""
                                    tipsInputShown = false
                                }
                            ) {
                                Icon(imageVector = Icons.Filled.Close, contentDescription = null)
                            }
                        }
                    )

                    LaunchedEffect(key1 = Unit) {
                        focusRequester.requestFocus()
                    }
                }
            }
        }
    }
}


val LocalUUID = compositionLocalOf<String> {
    error("No UUID provided")
}