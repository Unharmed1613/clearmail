package eu.clearmail.app.ui.setup

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.ui.openBatterySettings
import eu.clearmail.app.ui.theme.clearColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** When the user learns of new messages. */
@Composable
fun DeliveryChoice(push: Boolean, onChoose: (push: Boolean) -> Unit) = Column(Modifier.selectableGroup()) {
    Choice(!push, stringResource(R.string.every_15_minutes), stringResource(R.string.every_15_minutes_detail)) { onChoose(false) }
    Choice(push, stringResource(R.string.push), stringResource(R.string.push_detail)) { onChoose(true) }
}

@Composable
private fun Choice(chosen: Boolean, text: String, detail: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 8.dp),
) {
    RadioButton(chosen, onClick = null, Modifier.padding(top = 2.dp, end = 12.dp))
    Column {
        Text(text)
        Text(detail, color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Whether Android would still show its question about notifications. After two refusals it stays silent. */
fun Activity.canAskForNotices(asked: Boolean): Boolean = Build.VERSION.SDK_INT >= 33 &&
    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
    (!asked || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))

/**
 * What a choice needs from the user, to be called after it is stored: once the permission for notifications, and for push that the
 * phone does not end the connection. [onDone] runs after that, whatever the answers are.
 */
@Composable
fun rememberDeliveryQuestions(graph: Graph, onDone: () -> Unit): (push: Boolean) -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onDone)
    var push by rememberSaveable { mutableStateOf(false) }
    var explaining by rememberSaveable { mutableStateOf(false) }
    fun goOn() {
        if (push && !graph.limits.batteryExempt) explaining = true else done()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { goOn() }
    if (explaining) {
        fun close() {
            explaining = false
            done()
        }
        AlertDialog(
            onDismissRequest = ::close,
            text = { Text(stringResource(R.string.battery_question)) },
            confirmButton = { TextButton({ context.openBatterySettings(); close() }) { Text(stringResource(R.string.open_setting)) } },
            dismissButton = { TextButton(::close) { Text(stringResource(R.string.later)) } },
        )
    }
    return { chosen ->
        push = chosen
        scope.launch {
            val asked = graph.settings.noticesAsked.first()
            if (!asked && activity?.canAskForNotices(false) == true) {
                graph.settings.setNoticesAsked()
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                goOn()
            }
        }
    }
}
