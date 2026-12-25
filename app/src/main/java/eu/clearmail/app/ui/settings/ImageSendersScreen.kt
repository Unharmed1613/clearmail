package eu.clearmail.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.ImageSender
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.theme.clearColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ImageSendersViewModel(private val graph: Graph) : ViewModel() {
    /** Null until they are read. */
    val senders: StateFlow<List<ImageSender>?> = graph.db.imageSenders().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun remove(address: String) {
        graph.scope.launch { graph.db.imageSenders().remove(address) }
    }
}

/** The senders whose images are always shown. */
@Composable
fun ImageSendersScreen(graph: Graph, onBack: () -> Unit) {
    val model = viewModel { ImageSendersViewModel(graph) }
    val current by model.senders.collectAsStateWithLifecycle()
    ScreenFrame(stringResource(R.string.images_always), onBack) { padding ->
        val senders = current ?: return@ScreenFrame
        if (senders.isEmpty()) {
            Text(stringResource(R.string.no_image_senders), Modifier.padding(padding).padding(16.dp), color = clearColors.body)
            return@ScreenFrame
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    stringResource(R.string.image_senders_hint), Modifier.padding(16.dp),
                    color = clearColors.body, style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(senders, key = { it.address }) { sender ->
                Row(
                    Modifier.fillMaxWidth().background(clearColors.raised).heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(sender.address, Modifier.weight(1f).padding(end = 8.dp))
                    val spoken = stringResource(R.string.remove_item, sender.address)
                    TextButton({ model.remove(sender.address) }, Modifier.semantics { contentDescription = spoken }) { Text(stringResource(R.string.remove)) }
                }
                HorizontalDivider(color = clearColors.soft)
            }
        }
    }
}
