package eu.clearmail.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import eu.clearmail.app.R

/** Title bar and content. [onBack] null: no way back is shown. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenFrame(
    title: String,
    onBack: (() -> Unit)?,
    snackbar: SnackbarHostState? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = Scaffold(
    topBar = {
        TopAppBar(
            title = { ScreenTitle(title) },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                }
            },
            actions = actions,
        )
    },
    snackbarHost = { if (snackbar != null) Notices(snackbar) },
    bottomBar = bottomBar,
    content = content,
)

/** Becomes smaller before it is cut off: with large text many titles do not fit. */
@Composable
fun ScreenTitle(title: String) = Text(
    title, Modifier.semantics { heading() }, autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 22.sp),
    maxLines = 1, overflow = TextOverflow.Ellipsis,
)

/** With large text a button beside other text leaves too little room for whole words. */
@Composable
fun hasLargeText() = LocalDensity.current.fontScale > 1.3f

@Composable
fun Notices(snackbar: SnackbarHostState) = SnackbarHost(snackbar) { Snackbar(it, actionOnNewLine = hasLargeText()) }
