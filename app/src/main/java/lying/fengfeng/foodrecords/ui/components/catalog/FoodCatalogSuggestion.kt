// Added in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.ui.components.catalog

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.catalog.FoodCatalog
import lying.fengfeng.foodrecords.catalog.FoodCatalogEntry
import lying.fengfeng.foodrecords.catalog.FoodCatalogRepository

/**
 * Reusable for manual food entry and receipt rows. It only returns an explicitly
 * selected reference entry; callers may not infer an actual food expiry date.
 * Set allowApply=false for a record with a manufacturer/date label, or to use
 * this dialog purely as a reference.
 */
@Composable
fun FoodCatalogSuggestionDialog(
    query: String,
    onDismiss: () -> Unit,
    allowApply: Boolean = true,
    onSelectedReference: ((FoodCatalogEntry) -> Unit)? = null,
    startDateDisplay: String? = null
) {
    var search by rememberSaveable(query) { mutableStateOf(query) }
    var selectedId by rememberSaveable(query) { mutableStateOf<String?>(null) }
    var confirmed by rememberSaveable(query) { mutableStateOf(false) }
    val context = LocalContext.current
    var references by remember { mutableStateOf<FoodCatalogRepository.References?>(null) }
    var viewUnverified by rememberSaveable(query) { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            references = withContext(Dispatchers.IO) { FoodCatalogRepository.references(context.applicationContext) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        }
    }
    val referenceView = references?.view(viewUnverified)
    val unverified = referenceView?.reviewedForApplication == false
    val snapshot = referenceView?.snapshot
    val matches = remember(snapshot, search) { snapshot?.suggest(search).orEmpty() }
    val selected = matches.firstOrNull { it.id == selectedId }
    val matchesOriginal = selected != null &&
        (query.isBlank() || (selected.aliases + selected.name).any {
            FoodCatalog.normalize(it) == FoodCatalog.normalize(query)
        })
    val application = referenceView?.applicationCandidate(selected?.id, query,
        allowApply && onSelectedReference != null, confirmed)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.catalog_title)) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.catalog_caution), color = MaterialTheme.colorScheme.primary)
                if (references?.serverUnverified != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = unverified, onCheckedChange = {
                            viewUnverified = it
                            selectedId = null
                            confirmed = false
                        })
                        Text(stringResource(R.string.catalog_view_server_unverified),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (referenceView != null) {
                    Text(stringResource(if (unverified) R.string.catalog_unverified_warning else R.string.catalog_reviewed_seed),
                        color = if (unverified) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = {
                        if (it.length <= 120) {
                            search = it
                            selectedId = null
                            confirmed = false
                        }
                    },
                    label = { Text(stringResource(R.string.catalog_search_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                when {
                    loadFailed -> Text(stringResource(R.string.catalog_load_failed))
                    snapshot == null -> CircularProgressIndicator(Modifier.size(24.dp))
                    search.isBlank() -> Text(stringResource(R.string.catalog_search_hint))
                    matches.isEmpty() -> Text(stringResource(R.string.catalog_no_match))
                    else -> {
                        Text(stringResource(R.string.catalog_select_conditions))
                        matches.forEach { entry ->
                            val storage = when (entry.storageMethod) {
                                "refrigerated" -> stringResource(R.string.catalog_refrigerated)
                                "frozen" -> stringResource(R.string.catalog_frozen)
                                else -> stringResource(R.string.catalog_room)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    selectedId = entry.id
                                    confirmed = false
                                }.padding(vertical = 4.dp)
                            ) {
                                RadioButton(
                                    selected = selectedId == entry.id,
                                    onClick = {
                                        selectedId = entry.id
                                        confirmed = false
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text("${entry.name} · ${entry.category}", style = MaterialTheme.typography.titleSmall)
                                    Text("$storage · ${entry.temperature}", style = MaterialTheme.typography.bodySmall)
                                    Text(entry.conditions, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                selected?.let { entry ->
                    HorizontalDivider()
                    val range = if (entry.minDays == 0 && entry.maxDays == 0) {
                        stringResource(R.string.catalog_same_day)
                    } else stringResource(R.string.catalog_range, entry.minDays, entry.maxDays)
                    Text(stringResource(R.string.catalog_estimate, range), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.catalog_reference_days, entry.suggestedDays))
                    if (!unverified) {
                        Text(stringResource(R.string.catalog_calendar_reminder_days, entry.referenceReminderDays),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text(entry.notes, style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.catalog_evidence_url), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(entry.evidenceUrl)))
                        } catch (_: Exception) {
                            Toast.makeText(context, context.getString(R.string.update_open_failed), Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(entry.evidenceUrl, style = MaterialTheme.typography.bodySmall) }
                    when {
                        unverified -> Text(stringResource(R.string.catalog_unverified_view_only),
                            color = MaterialTheme.colorScheme.error)
                        !allowApply -> Text(stringResource(R.string.catalog_printed_priority))
                        onSelectedReference == null -> Text(stringResource(R.string.catalog_reference_only))
                        !matchesOriginal -> Text(stringResource(R.string.catalog_name_mismatch))
                        else -> {
                            startDateDisplay?.let {
                                Text(stringResource(R.string.catalog_existing_start_date, it),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                                Text(stringResource(R.string.catalog_confirm_conditions), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                snapshot?.let {
                    Text(stringResource(R.string.catalog_dataset_version, it.datasetVersion), style = MaterialTheme.typography.labelSmall)
                    Text(it.disclaimer, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (onSelectedReference != null && allowApply && !unverified) {
                TextButton(
                    enabled = application != null,
                    onClick = {
                        val entry = application ?: return@TextButton
                        onSelectedReference(entry)
                        onDismiss()
                    }
                ) { Text(stringResource(R.string.catalog_apply_reference)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.catalog_close)) } }
    )
}

/** For FamilySyncOption while its origin is active; never asks the user for another server. */
@Composable
fun FoodCatalogRefreshButton(configuredBaseUrl: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember(configuredBaseUrl) { mutableStateOf(false) }
    var result by remember(configuredBaseUrl) { mutableStateOf<String?>(null) }
    var failed by remember(configuredBaseUrl) { mutableStateOf(false) }
    Column(modifier) {
        TextButton(
            enabled = configuredBaseUrl.isNotBlank() && !loading,
            onClick = {
                loading = true
                failed = false
                result = null
                scope.launch {
                    try {
                        val snapshot = withContext(Dispatchers.IO) {
                            FoodCatalogRepository.refreshFromServer(context.applicationContext, configuredBaseUrl)
                        }
                        result = snapshot.datasetVersion
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        loading = false
                    }
                }
            }
        ) { Text(stringResource(if (loading) R.string.catalog_refreshing else R.string.catalog_refresh)) }
        Text(stringResource(R.string.catalog_refresh_privacy), style = MaterialTheme.typography.bodySmall)
        result?.let {
            Text(stringResource(R.string.catalog_dataset_version, it))
            Text(stringResource(R.string.catalog_server_refresh_notice), style = MaterialTheme.typography.bodySmall)
        }
        if (failed) Text(stringResource(R.string.catalog_refresh_failed))
    }
}
