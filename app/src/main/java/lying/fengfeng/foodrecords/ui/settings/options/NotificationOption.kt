// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.ui.settings.options

import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import lying.fengfeng.foodrecords.MainActivity
import lying.fengfeng.foodrecords.R
import lying.fengfeng.foodrecords.ui.FoodRecordsAppViewModel
import lying.fengfeng.foodrecords.ui.LocalActivityContext
import lying.fengfeng.foodrecords.ui.components.NumberPickerWithButtons

@Composable
fun NotificationOption(
    iconSize: Dp,
    titleFontSize: TextUnit,
    titlePadding: PaddingValues,
) {

    val activityContext = LocalActivityContext.current
    val appViewModel: FoodRecordsAppViewModel =
        viewModel(viewModelStoreOwner = (activityContext as MainActivity))

    var notificationOptionExpanded by remember { mutableStateOf(false) }
    val notificationEnabled by remember { appViewModel.isNotificationEnabled }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) appViewModel.enableNotification(activityContext)
        else Toast.makeText(activityContext, activityContext.getString(R.string.notification_permisson_failed),
            Toast.LENGTH_SHORT).show()
    }

    val daysBeforeNotification by remember { appViewModel.daysBeforeNotification }

    Column(
        modifier = Modifier
            .wrapContentSize()
            .padding(vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(12.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Notifications,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
                tint = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = stringResource(id = R.string.notification_option),
                fontSize = titleFontSize,
                modifier = Modifier.padding(paddingValues = titlePadding),
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.weight(1f))

            Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = null,
                modifier = Modifier
                    .size(iconSize)
                    .rotate(if (notificationOptionExpanded) 180f else 0f)
                    .clickable {
                        notificationOptionExpanded = !notificationOptionExpanded
                    },
                tint = MaterialTheme.colorScheme.onSurface
            )
        }

        AnimatedVisibility(visible = notificationOptionExpanded) {
            Column {
                Text(text = stringResource(R.string.reminder_explanation),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall)

                Row(
                    modifier = Modifier.padding(12.dp)
                ) {
                    Spacer(modifier = Modifier.size(iconSize))
                    Text(
                        text = stringResource(id = R.string.enable_notification),
                        fontSize = titleFontSize,
                        modifier = Modifier.padding(paddingValues = titlePadding),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    Checkbox(
                        checked = notificationEnabled,
                        onCheckedChange = {
                            if (!it) appViewModel.disableNotification(activityContext)
                            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(activityContext, Manifest.permission.POST_NOTIFICATIONS)
                                != PackageManager.PERMISSION_GRANTED) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else appViewModel.enableNotification(activityContext)
                        },
                        modifier = Modifier.size(iconSize)
                    )
                }

                Row(
                    modifier = Modifier.padding(12.dp)
                ) {
                    Spacer(modifier = Modifier.size(iconSize))
                    Text(
                        text = stringResource(id = R.string.days_of_advance_notice),
                        fontSize = titleFontSize,
                        modifier = Modifier.padding(paddingValues = titlePadding),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    NumberPickerWithButtons(
                        initialNumber = daysBeforeNotification,
                        maxNumber = 365,
                        onNumberChange = {
                            appViewModel.updateDaysBeforeNotification(it)
                        }
                    )
                }
            }

        }
    }
}