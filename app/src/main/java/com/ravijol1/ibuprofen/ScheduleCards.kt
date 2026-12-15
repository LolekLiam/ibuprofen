package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ravijol1.ibuprofen.data.*

@Composable
internal fun LessonFlag(label: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(Modifier.size(6.dp), shape = androidx.compose.foundation.shape.CircleShape, color = color) {}
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}


@Composable
internal fun LessonFlags(lesson: Lesson) {
    if (lesson.changeKind != null || lesson.assessment != null || lesson.homework.isNotEmpty() || lesson.notes.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            lesson.changeKind?.let { LessonFlag(it.label, MaterialTheme.colorScheme.tertiary) }
            if (lesson.assessment != null) LessonFlag("Assessment", MaterialTheme.colorScheme.error)
            if (lesson.homework.isNotEmpty()) LessonFlag("Homework", MaterialTheme.colorScheme.primary)
            if (lesson.notes.isNotEmpty()) LessonFlag("Notes", MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (lesson.isCancelled) Text("Cancelled", color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.labelLarge)
}
