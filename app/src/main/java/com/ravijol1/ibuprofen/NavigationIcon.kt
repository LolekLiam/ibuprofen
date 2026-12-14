package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable
internal fun NavigationIcon(tab: AppTab) {
    val drawable = when (tab) {
        AppTab.Public -> R.drawable.ic_nav_calendar_month
        AppTab.Child -> R.drawable.ic_nav_schedule
        AppTab.Grades -> R.drawable.ic_nav_grading
        AppTab.Login -> R.drawable.ic_nav_person
        AppTab.Settings -> R.drawable.ic_nav_tune
    }
    // NavigationBarItem already supplies the accessible tab label.
    Icon(painterResource(drawable), contentDescription = null, modifier = Modifier.size(24.dp),
        tint = MaterialTheme.colorScheme.onSurface)
}
