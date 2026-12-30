package eu.clearmail.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/** A menu lies above rows, so it must not have their color. */
@Composable
fun ClearMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    DropdownMenu(expanded, onDismissRequest, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, content = content)
