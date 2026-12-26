// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.ui.settings.options

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.entities.FoodInfo
import lying.fengfeng.foodrecords.utils.DateUtil
import lying.fengfeng.foodrecords.repository.AppRepo
import lying.fengfeng.foodrecords.sync.*
import lying.fengfeng.foodrecords.ui.components.catalog.FoodCatalogRefreshButton
import java.text.DateFormat
import java.util.Date

@Composable
internal fun FamilySyncOption() {
    val view by FamilySync.view.collectAsState()
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var inviteMode by remember { mutableStateOf(false) }
    var copyPersonal by remember { mutableStateOf(false) }
    var agreed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var invite by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var members by remember { mutableStateOf<List<FamilyMember>>(emptyList()) }
    var logout by remember { mutableStateOf(false) }
    var revoke by remember { mutableStateOf<FamilyMember?>(null) }
    var conflictConfirmation by remember { mutableStateOf<Pair<SyncConflict, Boolean>?>(null) }

    fun action(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; failed = false
            try { block() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(stringResource(R.string.family_title), style = MaterialTheme.typography.titleMedium)
        }
        val member = view.member
        Text(if (member == null) stringResource(R.string.family_local) else
            stringResource(R.string.family_connected, member.familyName, member.memberName))
        if (expanded) {
            Text(stringResource(R.string.family_explain), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            if (member == null) {
                if (view.phase == SyncPhase.AUTH) Text(stringResource(R.string.family_reauth), color = MaterialTheme.colorScheme.error)
                OutlinedTextField(value = origin, onValueChange = { origin = it }, enabled = !busy,
                    singleLine = true, label = { Text(stringResource(R.string.family_server)) },
                    placeholder = { Text("https://fridge.example.com") }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = inviteMode, onCheckedChange = { inviteMode = it; secret = "" }, enabled = !busy)
                    Text(stringResource(R.string.family_join_invite))
                }
                if (inviteMode) OutlinedTextField(value = name, onValueChange = { name = it.take(80) }, enabled = !busy,
                    singleLine = true, label = { Text(stringResource(R.string.family_name)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = secret, onValueChange = { secret = it.take(512) }, enabled = !busy,
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(if (inviteMode) R.string.family_invite else R.string.family_token)) },
                    modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = copyPersonal, onCheckedChange = { copyPersonal = it }, enabled = !busy)
                    Text(stringResource(R.string.family_copy_local))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = agreed, onCheckedChange = { agreed = it }, enabled = !busy)
                    Text(stringResource(R.string.family_consent))
                }
                Button(enabled = !busy && agreed && origin.isNotBlank() && secret.isNotBlank() &&
                    (!inviteMode || name.isNotBlank()), onClick = {
                    action {
                        FamilySync.connect(origin, secret, name, inviteMode, copyPersonal)
                        secret = ""; agreed = false; copyPersonal = false
                    }
                }) { Text(stringResource(R.string.family_connect)) }
            } else {
                Text(view.origin, style = MaterialTheme.typography.bodySmall)
                val status = when (view.phase) {
                    SyncPhase.LOCAL -> R.string.family_local
                    SyncPhase.WAITING -> R.string.family_wait
                    SyncPhase.SYNCING -> R.string.family_syncing
                    SyncPhase.READY -> R.string.family_ready
                    SyncPhase.ERROR -> R.string.family_offline
                    SyncPhase.AUTH -> R.string.family_auth
                    SyncPhase.RESTORE -> R.string.family_restore
                    SyncPhase.QUOTA -> R.string.family_quota
                }
                Text(stringResource(status))
                Text(stringResource(R.string.family_pending, view.pending, view.conflicts.size))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { action { FamilySync.retry() } }, enabled = !busy) {
                        Text(stringResource(R.string.family_sync_now))
                    }
                    TextButton(onClick = { logout = true }, enabled = !busy) {
                        Text(stringResource(R.string.family_logout))
                    }
                }
                FoodCatalogRefreshButton(configuredBaseUrl = view.origin)
                if (member.role == "owner") {
                    Button(onClick = { action { invite = FamilySync.createInvite() } }, enabled = !busy) {
                        Text(stringResource(R.string.family_new_invite))
                    }
                    invite?.let { (code, expires) ->
                        SelectionContainer { Text(code) }
                        Text(stringResource(R.string.family_expire_at,
                            DateFormat.getDateTimeInstance().format(Date(expires * 1000))))
                    }
                    TextButton(onClick = { action { members = FamilySync.members() } }, enabled = !busy) {
                        Text(stringResource(R.string.family_members))
                    }
                    members.forEach { m ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name + if (m.revoked) " · " + stringResource(R.string.family_revoked) else "",
                                Modifier.weight(1f))
                            if (m.id != member.memberId && !m.revoked && m.role != "owner") {
                                TextButton(onClick = { revoke = m }, enabled = !busy) { Text(stringResource(R.string.family_revoke)) }
                            }
                        }
                    }
                }
                if (view.conflicts.isNotEmpty()) {
                    HorizontalDivider()
                    Text(stringResource(R.string.family_conflicts), style = MaterialTheme.typography.titleMedium)
                    view.conflicts.forEach { conflict ->
                        key(conflict.id) {
                            Text(if (conflict.reason == "invalid") stringResource(R.string.family_invalid)
                                 else stringResource(R.string.family_conflict_reason))
                            Text(stringResource(R.string.family_local_version) + " " + describe(conflict.local))
                            Text(stringResource(R.string.family_remote_version) + " " + describe(conflict.remote))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { conflictConfirmation = conflict to true }, enabled = !busy && view.phase != SyncPhase.SYNCING && conflict.reason != "invalid") {
                                    Text(stringResource(R.string.family_keep_local))
                                }
                                TextButton(onClick = { conflictConfirmation = conflict to false }, enabled = !busy && view.phase != SyncPhase.SYNCING) {
                                    Text(stringResource(R.string.family_use_remote))
                                }
                            }
                        }
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) Text(stringResource(R.string.family_error), color = MaterialTheme.colorScheme.error)
        }
    }

    if (logout) AlertDialog(onDismissRequest = { logout = false }, title = { Text(stringResource(R.string.family_logout)) },
        text = { Text(stringResource(R.string.family_logout_confirm)) },
        confirmButton = { TextButton(onClick = { logout = false; action { FamilySync.logout(); invite = null; members = emptyList() } }) {
            Text(stringResource(R.string.family_continue)) } },
        dismissButton = { TextButton(onClick = { logout = false }) { Text(stringResource(R.string.family_cancel)) } })
    revoke?.let { m ->
        AlertDialog(onDismissRequest = { revoke = null }, title = { Text(stringResource(R.string.family_revoke)) },
            text = { Text(stringResource(R.string.family_revoke_confirm, m.name)) },
            confirmButton = { TextButton(onClick = { revoke = null; action { FamilySync.revoke(m.id); members = FamilySync.members() } }) {
                Text(stringResource(R.string.family_continue)) } },
            dismissButton = { TextButton(onClick = { revoke = null }) { Text(stringResource(R.string.family_cancel)) } })
    }
    conflictConfirmation?.let { (conflict, keep) ->
        AlertDialog(onDismissRequest = { conflictConfirmation = null },
            title = { Text(stringResource(if (keep) R.string.family_keep_local else R.string.family_use_remote)) },
            text = { Text(stringResource(if (keep && conflict.remote == null && conflict.remoteRevision > 0 && conflict.local != null) R.string.family_clone_confirm else if (keep) R.string.family_keep_confirm else R.string.family_remote_confirm)) },
            confirmButton = { TextButton(onClick = { conflictConfirmation = null; action { FamilySync.resolve(conflict, keep) } }) {
                Text(stringResource(R.string.family_continue)) } },
            dismissButton = { TextButton(onClick = { conflictConfirmation = null }) { Text(stringResource(R.string.family_cancel)) } })
    }
}

@Composable
private fun describe(food: FoodInfo?): String {
    if (food == null) return stringResource(R.string.family_deleted)
    return stringResource(R.string.family_food_description, food.foodName, food.amount,
        food.foodType, DateUtil.dateWithFormat(food.productionDate.toLongOrNull() ?: 0L, AppRepo.getDateFormat()),
        DateUtil.getExpirationDate(food), food.shelfLife, food.tips)
}
