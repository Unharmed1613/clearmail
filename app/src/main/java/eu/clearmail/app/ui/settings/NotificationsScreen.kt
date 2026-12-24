package eu.clearmail.app.ui.settings

import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.push.PushState
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.list.rememberTimes
import eu.clearmail.app.ui.openAccountNoticeSettings
import eu.clearmail.app.ui.openAppSettings
import eu.clearmail.app.ui.openBatterySettings
import eu.clearmail.app.ui.openNoticeSettings
import eu.clearmail.app.ui.problemDetail
import eu.clearmail.app.ui.setup.canAskForNotices
import eu.clearmail.app.ui.theme.clearColors
import kotlinx.coroutines.launch

/** Whether new messages get through, and what to do if not. */
@Composable
fun NotificationsScreen(graph: Graph, onBack: () -> Unit) {
    val model = viewModel { NotificationsViewModel(graph) }
    val current by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.lookAgain() }
    val time = rememberTimes()
    ScreenFrame(stringResource(R.string.notifications), onBack) { padding ->
        val state = current ?: return@ScreenFrame
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                if (state.checks.isEmpty()) Text(stringResource(R.string.all_is_well), Modifier.padding(16.dp))
                for (check in state.checks) Check(check, state, model)
            }
            SectionTitle(stringResource(R.string.accounts))
            for (account in state.accounts) {
                Column(
                    Modifier.fillMaxWidth().background(clearColors.raised).padding(horizontal = 16.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
                ) {
                    Text(account.email, color = clearColors.heading)
                    DeliveryLines(account, time)
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val at = state.backgroundAt
                Text(if (at == null) stringResource(R.string.background_never) else stringResource(R.string.background_at, time(at)))
                Button({ model.sendTest() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.send_test_notice)) }
                Text(stringResource(R.string.interval_explained), color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** When the account was fetched, whether push is connected, and what is wrong. */
@Composable
private fun DeliveryLines(account: Delivery, time: (Long) -> String) {
    val style = MaterialTheme.typography.bodyMedium
    Text(fetchedText(account, time), color = clearColors.body, style = style)
    if (account.push) {
        val state = when (account.pushState) {
            PushState.WAITING -> R.string.push_connected
            PushState.CONNECTING -> R.string.push_connecting
            PushState.NO_CONNECTION, PushState.SIGN_IN -> R.string.push_not_connected
            null -> R.string.push_not_running
        }
        Text(stringResource(state), color = clearColors.body, style = style)
    }
    account.problem?.let { Text(problemDetail(LocalResources.current, it), color = clearColors.error, style = style) }
}

@Composable
private fun Check(check: NoticeCheck, state: NotificationsState, model: NotificationsViewModel) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.lookAgain() }
    val text = when (check) {
        NoticeCheck.NOT_ALLOWED -> stringResource(R.string.check_not_allowed)
        NoticeCheck.ACCOUNT_BLOCKED ->
            stringResource(R.string.check_account_blocked, state.accounts.filter { it.accountId in state.blocked }.joinToString(", ") { it.email })
        NoticeCheck.BACKGROUND_RESTRICTED -> stringResource(R.string.check_background)
        NoticeCheck.BATTERY_LIMITS_PUSH -> stringResource(R.string.battery_question)
        NoticeCheck.PUSH_NOT_RUNNING -> stringResource(R.string.check_push)
    }
    val button = when (check) {
        NoticeCheck.NOT_ALLOWED -> R.string.allow
        NoticeCheck.PUSH_NOT_RUNNING -> R.string.connect_again
        else -> R.string.open_setting
    }
    fun solve() {
        when (check) {
            NoticeCheck.NOT_ALLOWED -> scope.launch {
                if (activity?.canAskForNotices(model.asked()) == true) {
                    model.nowAsked()
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    context.openNoticeSettings()
                }
            }
            NoticeCheck.ACCOUNT_BLOCKED -> context.openAccountNoticeSettings(state.blocked.min())
            NoticeCheck.BACKGROUND_RESTRICTED -> context.openAppSettings()
            NoticeCheck.BATTERY_LIMITS_PUSH -> context.openBatterySettings()
            NoticeCheck.PUSH_NOT_RUNNING -> model.reconnect()
        }
    }
    Row(Modifier.fillMaxWidth().background(clearColors.soft).padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
        Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = clearColors.error)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(text, Modifier.padding(end = 12.dp))
            TextButton(::solve, Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text(stringResource(button)) }
        }
    }
}
