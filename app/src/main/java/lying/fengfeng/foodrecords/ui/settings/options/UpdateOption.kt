// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.ui.settings.options

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lying.fengfeng.foodrecords.BuildConfig
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.updates.GitHubUpdates
import lying.fengfeng.foodrecords.updates.ReleaseVersion

@Composable
fun GitHubUpdateOption() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeBeta by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<GitHubUpdates.Release?>(null) }
    var status by remember { mutableIntStateOf(0) }
    fun openPage(url: String) {
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: Exception) { status = R.string.update_open_failed }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.update_version, BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = includeBeta, enabled = !loading, onCheckedChange = {
                includeBeta = it
                result = null
                status = 0
            })
            Text(stringResource(R.string.update_include_beta))
        }
        Button(enabled = !loading, onClick = {
            loading = true; result = null; status = 0
            val beta = includeBeta
            scope.launch {
                try {
                    val release = withContext(Dispatchers.IO) { GitHubUpdates.latest(beta) }
                    val current = ReleaseVersion.parse(BuildConfig.VERSION_NAME)
                    when {
                        release == null -> status = R.string.update_no_release
                        current == null -> status = R.string.update_unknown_version
                        GitHubUpdates.isNewer(release, current) -> result = release
                        else -> status = R.string.update_current
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { status = R.string.update_failed }
                finally { loading = false }
            }
        }) {
            Text(stringResource(if (loading) R.string.update_checking else R.string.update_check))
        }
        if (status != 0) Text(stringResource(status), style = MaterialTheme.typography.bodySmall)
        result?.let { release ->
            Text(stringResource(R.string.update_available, release.tag),
                color = MaterialTheme.colorScheme.primary)
            if (release.notes.isNotBlank()) Text(release.notes, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { openPage(release.page) }) {
                Text(stringResource(R.string.update_open_release))
            }
        }
        TextButton(onClick = { openPage(GitHubUpdates.RELEASES) }) {
            Text(stringResource(R.string.update_all_releases))
        }
    }
}
