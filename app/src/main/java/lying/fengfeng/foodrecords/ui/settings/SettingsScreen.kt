// Modified in the l610128078 FoodRecords community fork, December 2026.
// Original project: NielsLee/FoodRecords, Apache License 2.0; see LICENSE and NOTICE.
package lying.fengfeng.foodrecords.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lying.fengfeng.foodrecords.ui.settings.options.AboutAppOption
import lying.fengfeng.foodrecords.ui.settings.options.FamilySyncOption
import lying.fengfeng.foodrecords.ui.settings.options.DateFormatOption
import lying.fengfeng.foodrecords.ui.settings.options.FoodTypeOption
import lying.fengfeng.foodrecords.ui.settings.options.NotificationOption
import lying.fengfeng.foodrecords.ui.settings.options.ShelfLifeOption
import lying.fengfeng.foodrecords.ui.settings.options.ThemeOption

@Composable
fun SettingsScreen(
    snackBarHostState: SnackbarHostState
) {

    val scrollState = rememberScrollState()
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.verticalScroll(scrollState)
    ) {

        val iconSize = 24.dp
        val bigIconSize = 30.dp
        val titleFontSize = 14.sp
        val subTitleFontSize = 12.sp
        val titlePadding = PaddingValues(start = 8.dp)

        // 种类设置
        FoodTypeOption(
            iconSize = iconSize,
            titleFontSize = titleFontSize,
            subTitleFontSize = subTitleFontSize,
            snackBarHostState = snackBarHostState
        )

        // 保质期设置
        ShelfLifeOption(
            iconSize = iconSize,
            titleFontSize = titleFontSize,
            titlePadding = titlePadding,
            subTitleFontSize = subTitleFontSize,
            snackBarHostState = snackBarHostState
        )

        // 日期格式设置
        DateFormatOption(
            iconSize = iconSize,
            titleFontSize = titleFontSize,
            subTitleFontSize = subTitleFontSize
        )

        // 提醒设置
        NotificationOption(
            iconSize = iconSize,
            titleFontSize = titleFontSize,
            titlePadding = titlePadding
        )

        // 主题设置
        ThemeOption(
            iconSize = iconSize,
            titleFontSize = titleFontSize,
            titlePadding = titlePadding
        )

        FamilySyncOption()

        // 关于应用
        AboutAppOption(
            iconSize = iconSize,
            titleFontSize = titleFontSize,
            titlePadding = titlePadding
        )
    }
}