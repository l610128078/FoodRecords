// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.receipt

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.backup.CsvBackup
import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.notification.ExpiryReminderPolicy
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

private fun receiptCapture(context: Context, filename: String?): File? =
    filename?.takeIf { it.matches(Regex("receipt-[0-9a-f-]{36}\\.jpg")) }
        ?.let { File(File(context.cacheDir, "receipt-captures"), it) }

private fun disposeCameraFile(context: Context, file: File?) {
    if (file == null) return
    runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".receiptfiles", file)
        context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
    file.delete()
}

/** Receipt images/transcript stay transient; only confirmed inventory fields reach the repository. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptImportDialog(
    onDismiss: () -> Unit,
    sharedInventory: Boolean = false,
    saveEntries: suspend (List<CsvBackup.Entry>, Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drafts = remember { mutableStateListOf<Draft>() }
    var purchaseDate by remember { mutableStateOf("") }
    var rawText by remember { mutableStateOf("") }
    var showRaw by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf(ReceiptPhase.IDLE) }
    val busy = phase.busy
    var sharedConsent by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var pickerTarget by remember { mutableStateOf<String?>(null) }
    var pendingCapture by rememberSaveable { mutableStateOf<String?>(null) }
    // Stable input URI through activity recreation while external camera/gallery is open.
    var pendingRead by rememberSaveable { mutableStateOf<String?>(null) }

    fun applyText(text: String) {
        val parsed = ReceiptParser.parse(text)
        rawText = text.take(60_000)
        drafts.clear()
        drafts.addAll(candidateDrafts(parsed.items))
        purchaseDate = parsed.purchaseDate?.toString().orEmpty()
        status = if (drafts.isEmpty()) context.getString(R.string.receipt_no_items)
            else context.getString(R.string.receipt_found, drafts.size)
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) pendingRead = uri.toString()
    }
    val cameraContract = remember {
        object : ActivityResultContracts.TakePicture() {
            override fun createIntent(context: Context, input: Uri): Intent =
                super.createIntent(context, input).apply {
                    clipData = ClipData.newRawUri("receipt image", input)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
        }
    }
    val camera = rememberLauncherForActivityResult(cameraContract) { success ->
        val file = receiptCapture(context, pendingCapture)
        if (success && file?.isFile == true && file.length() > 0) {
            pendingRead = FileProvider.getUriForFile(context, context.packageName + ".receiptfiles", file).toString()
        } else {
            disposeCameraFile(context, file)
            pendingCapture = null
            status = context.getString(R.string.receipt_camera_cancelled)
        }
    }
    fun launchCamera() {
        if (busy || pendingRead != null || pendingCapture != null) return
        try {
            val name = "receipt-${UUID.randomUUID()}.jpg"
            val file = receiptCapture(context, name) ?: error("Invalid filename")
            check(file.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
            check(file.createNewFile())
            pendingCapture = name
            camera.launch(FileProvider.getUriForFile(context, context.packageName + ".receiptfiles", file))
        } catch (e: Exception) {
            disposeCameraFile(context, receiptCapture(context, pendingCapture))
            pendingCapture = null
            status = context.getString(R.string.receipt_camera_unavailable)
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else status = context.getString(R.string.receipt_camera_permission)
    }

    LaunchedEffect(Unit) {
        // Only app-owned old camera cache; never delete the original gallery file.
        val cutoff = System.currentTimeMillis() - 86_400_000L
        File(context.cacheDir, "receipt-captures").listFiles()?.forEach {
            if (it.name != pendingCapture && receiptCapture(context, it.name) != null && it.lastModified() < cutoff) it.delete()
        }
    }
    LaunchedEffect(pendingRead) {
        val requested = pendingRead ?: return@LaunchedEffect
        val ownedFile = receiptCapture(context, pendingCapture)
        phase = ReceiptPhase.RECOGNIZING
        status = context.getString(R.string.receipt_recognizing)
        try {
            applyText(ReceiptOcr.read(context, Uri.parse(requested)))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            status = context.getString(R.string.receipt_ocr_failed)
        } catch (_: OutOfMemoryError) {
            status = context.getString(R.string.receipt_ocr_failed)
        } finally {
            disposeCameraFile(context, ownedFile)
            pendingCapture = null
            pendingRead = null
            phase = ReceiptPhase.IDLE
        }
    }

    fun close() {
        if (!phase.canDismiss) return
        // Recognition doesn't touch inventory. Dismiss immediately, even while
        // ML Kit is still working; LaunchedEffect cancellation prevents stale UI updates.
        // Its finally block releases the bitmap/recognizer and app-owned camera capture.
        if (phase != ReceiptPhase.RECOGNIZING) {
            disposeCameraFile(context, receiptCapture(context, pendingCapture))
            pendingCapture = null
            pendingRead = null
        }
        onDismiss()
    }
    val selected = drafts.filter { it.selected }
    val canSave = !busy && pendingRead == null && pendingCapture == null && selected.isNotEmpty() &&
        (!sharedInventory || sharedConsent) && selected.all { it.isValid() && (!sharedInventory || (it.expiryMillis(ZoneId.systemDefault()) ?: 0L) <= 9_999_999_999_999L) } && (purchaseDate.isBlank() || parsedDate(purchaseDate) != null)

    Dialog(
        onDismissRequest = { close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, dismissOnBackPress = phase.canDismiss)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.receipt_import), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { close() }, enabled = phase.canDismiss) {
                        Text(stringResource(if (phase == ReceiptPhase.RECOGNIZING) R.string.receipt_cancel_recognition else R.string.receipt_close))
                    }
                }
                if (busy) CircularProgressIndicator()
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text(stringResource(R.string.receipt_privacy), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.receipt_review_warning), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                                    launchCamera()
                                else permission.launch(Manifest.permission.CAMERA)
                            }, enabled = !busy && pendingRead == null && pendingCapture == null) { Text(stringResource(R.string.receipt_camera)) }
                            Button(onClick = {
                                try { gallery.launch("image/*") } catch (_: Exception) {
                                    status = context.getString(R.string.receipt_gallery_unavailable)
                                }
                            }, enabled = !busy && pendingRead == null && pendingCapture == null) { Text(stringResource(R.string.receipt_gallery)) }
                        }
                        TextButton(onClick = { showRaw = !showRaw }, enabled = !busy) { Text(stringResource(R.string.receipt_text_input)) }
                        if (showRaw) {
                            OutlinedTextField(rawText, { if (it.length <= 60000) rawText = it },
                                label = { Text(stringResource(R.string.receipt_raw_text)) }, modifier = Modifier.fillMaxWidth(),
                                enabled = !busy, minLines = 3, maxLines = 8)
                            TextButton(onClick = { applyText(rawText) }, enabled = !busy) { Text(stringResource(R.string.receipt_parse_text)) }
                        }
                        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(purchaseDate, { purchaseDate = it.take(10) }, modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.receipt_purchase_date)) }, singleLine = true, enabled = !busy,
                            isError = purchaseDate.isNotBlank() && parsedDate(purchaseDate) == null)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { if (drafts.size < 200) drafts.add(Draft()) }, enabled = !busy && drafts.size < 200) {
                                Text(stringResource(R.string.receipt_add_row))
                            }
                            TextButton(onClick = { pickerTarget = "all" }, enabled = !busy && selected.isNotEmpty()) {
                                Text(stringResource(R.string.receipt_same_expiry))
                            }
                        }
                    }
                    itemsIndexed(drafts, key = { _, item -> item.id }) { _, draft ->
                        fun update(updated: Draft) {
                            drafts.indexOfFirst { it.id == updated.id }.takeIf { it >= 0 }?.let { drafts[it] = updated }
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(draft.selected, { update(draft.copy(selected = it)) }, enabled = !busy)
                                    Text(stringResource(R.string.receipt_include_row), modifier = Modifier.weight(1f))
                                    TextButton(onClick = { drafts.removeAll { it.id == draft.id } }, enabled = !busy) {
                                        Text(stringResource(R.string.receipt_remove_row))
                                    }
                                }
                                OutlinedTextField(draft.name, { update(draft.copy(name = it.take(160))) }, modifier = Modifier.fillMaxWidth(),
                                    label = { Text(stringResource(R.string.receipt_food_name)) }, enabled = !busy, singleLine = true,
                                    isError = draft.selected && draft.name.isBlank())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(draft.amount, { update(draft.copy(amount = it.take(5))) },
                                        label = { Text(stringResource(R.string.receipt_amount)) }, modifier = Modifier.weight(1f),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), enabled = !busy,
                                        singleLine = true, isError = draft.selected && draft.amount.toIntOrNull()?.let { it in 1..99999 } != true)
                                    OutlinedTextField(draft.unit, { update(draft.copy(unit = it.take(40))) }, modifier = Modifier.weight(1f),
                                        label = { Text(stringResource(R.string.receipt_unit)) }, enabled = !busy, singleLine = true)
                                }
                                if (draft.measurement.isNotBlank()) {
                                    OutlinedTextField(draft.measurement, { update(draft.copy(measurement = it.take(40))) }, modifier = Modifier.fillMaxWidth(),
                                        label = { Text(stringResource(R.string.receipt_measured_quantity)) }, enabled = !busy, singleLine = true)
                                }
                                OutlinedTextField(draft.category, { update(draft.copy(category = it.take(100))) }, modifier = Modifier.fillMaxWidth(),
                                    label = { Text(stringResource(R.string.receipt_category)) }, enabled = !busy, singleLine = true)
                                OutlinedTextField(draft.expiry, { update(draft.copy(expiry = it.take(10))) }, modifier = Modifier.fillMaxWidth(),
                                    label = { Text(stringResource(R.string.receipt_expiry)) }, enabled = !busy, singleLine = true,
                                    isError = draft.selected && parsedDate(draft.expiry) == null)
                                TextButton(onClick = { pickerTarget = draft.id }, enabled = !busy) {
                                    Text(stringResource(R.string.receipt_pick_date))
                                }
                            }
                        }
                    }
                }
                Text(stringResource(R.string.receipt_selected_count, selected.size), style = MaterialTheme.typography.bodyMedium)
                if (sharedInventory) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(sharedConsent, { sharedConsent = it }, enabled = !busy)
                    Text(stringResource(R.string.receipt_family_consent))
                }
                Button(onClick = {
                    // Capture explicitly confirmed data; purchase date is *only* a note.
                    if (!canSave || phase.busy) return@Button
                    val zone = ZoneId.systemDefault()
                    val current = runCatching { validateBatch(drafts.toList(), purchaseDate, zone) }
                        .getOrElse { return@Button }
                    val purchase = purchaseDate
                    phase = ReceiptPhase.SAVING
                    scope.launch {
                        try {
                            val entries = current.map { item ->
                                val notes = buildList {
                                    if (purchase.isNotBlank()) add(context.getString(R.string.receipt_purchase_note, purchase))
                                    if (item.unit.isNotBlank()) add(context.getString(R.string.receipt_unit_note, item.unit.trim()))
                                    if (item.measurement.isNotBlank()) add(context.getString(R.string.receipt_measurement_note, item.measurement.trim()))
                                }.joinToString("\n")
                                CsvBackup.Entry(FoodInfo(
                                    foodName = item.name.trim(), productionDate = "0", foodType = item.category.trim(),
                                    shelfLife = "0", expirationDate = item.expiryMillis(zone)!!.toString(),
                                    uuid = item.id, amount = item.amount.toInt(), tips = notes
                                ), null)
                            }
                            saveEntries(entries, sharedConsent)
                            onDismiss()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            status = context.getString(R.string.receipt_save_failed)
                        } finally {
                            phase = ReceiptPhase.IDLE
                        }
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = canSave) {
                    Text(stringResource(R.string.receipt_save))
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    pickerTarget?.let { target ->
        val current = drafts.firstOrNull { it.id == target }?.expiry?.let { parsedDate(it) }
        val pickerState = rememberDatePickerState(initialSelectedDateMillis =
            current?.takeIf { it.year in 1900..2100 }?.let(ExpiryReminderPolicy::pickerDateMillis))
        DatePickerDialog(onDismissRequest = { pickerTarget = null },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { chosen ->
                        val iso = Instant.ofEpochMilli(chosen).atZone(ZoneOffset.UTC).toLocalDate().toString()
                        drafts.indices.forEach { index ->
                            val item = drafts[index]
                            if (item.id == target || (target == "all" && item.selected)) drafts[index] = item.copy(expiry = iso)
                        }
                    }
                    pickerTarget = null
                }, enabled = pickerState.selectedDateMillis != null) { Text(stringResource(R.string.receipt_confirm_date)) }
            }, dismissButton = {
                TextButton(onClick = { pickerTarget = null }) { Text(stringResource(R.string.receipt_close)) }
            }) { DatePicker(pickerState) }
    }
}
