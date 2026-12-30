package eu.clearmail.app.ui.settings

import android.database.sqlite.SQLiteConstraintException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.room.withTransaction
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.mail.normalAddress
import eu.clearmail.app.mail.onOneLine
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.theme.clearColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val NONE = -1L
private const val NEW = 0L

class IdentitiesViewModel(private val graph: Graph, private val accountId: Long) : ViewModel() {
    private val dao = graph.db.identities()

    /** The default comes first. */
    val identities: StateFlow<List<IdentityEntity>> = dao.observeAll().map { all -> all.filter { it.accountId == accountId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var error by mutableStateOf<Int?>(null)
        private set

    fun clearError() {
        error = null
    }

    /** [id] 0: a new one. */
    fun save(id: Long, name: String, address: String, onDone: () -> Unit) {
        val clean = normalAddress(address)
        if (clean == null) {
            error = R.string.address_invalid
            return
        }
        viewModelScope.launch {
            try {
                graph.db.withTransaction {
                    val known = dao.get(id)
                    if (known != null) {
                        dao.update(known.copy(name = name.onOneLine(), address = clean))
                    } else {
                        val last = dao.ofAccount(accountId).maxOfOrNull { it.position } ?: -1
                        dao.insert(IdentityEntity(accountId = accountId, name = name.onOneLine(), address = clean, position = last + 1))
                    }
                }
                error = null
                onDone()
            } catch (_: SQLiteConstraintException) {
                error = R.string.sender_exists
            }
        }
    }

    fun makeDefault(id: Long) {
        viewModelScope.launch {
            graph.db.withTransaction {
                dao.ofAccount(accountId).sortedBy { it.id != id }.forEachIndexed { i, identity -> dao.update(identity.copy(position = i)) }
            }
        }
    }

    /** An account always has a sender. Drafts with the removed one take the default. */
    fun remove(id: Long) {
        viewModelScope.launch {
            graph.db.withTransaction { if (dao.ofAccount(accountId).size > 1) dao.delete(id) }
        }
    }
}

@Composable
fun IdentitiesScreen(graph: Graph, accountId: Long, onBack: () -> Unit) {
    val model = viewModel { IdentitiesViewModel(graph, accountId) }
    val identities by model.identities.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableLongStateOf(NONE) }
    fun open(id: Long) {
        model.clearError()
        open = if (open == id) NONE else id
    }
    ScreenFrame(stringResource(R.string.senders), onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            for ((i, identity) in identities.withIndex()) {
                val details = listOfNotNull(identity.address.takeIf { identity.name.isNotBlank() }, stringResource(R.string.default_sender).takeIf { i == 0 })
                SettingsRow(identity.name.ifBlank { identity.address }, details.joinToString("\n").ifEmpty { null }) { open(identity.id) }
                if (open == identity.id) {
                    Editor(identity, model, { open = NONE }) {
                        if (i > 0) TextButton({ model.makeDefault(identity.id); open = NONE }) { Text(stringResource(R.string.use_as_default)) }
                        if (identities.size > 1) {
                            TextButton({ model.remove(identity.id); open = NONE }) { Text(stringResource(R.string.remove), color = clearColors.error) }
                        }
                    }
                }
            }
            SettingsRow(stringResource(R.string.add_sender), color = clearColors.action) { open(NEW) }
            if (open == NEW) {
                Editor(null, model, { open = NONE }) {}
            }
        }
    }
}

@Composable
private fun Editor(identity: IdentityEntity?, model: IdentitiesViewModel, onDone: () -> Unit, more: @Composable () -> Unit) = Column(
    Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    var name by rememberSaveable(identity?.id) { mutableStateOf(identity?.name.orEmpty()) }
    var address by rememberSaveable(identity?.id) { mutableStateOf(identity?.address.orEmpty()) }
    if (identity == null) Text(stringResource(R.string.sender_must_be_allowed), color = clearColors.body)
    NameField(name) { name = it }
    OutlinedTextField(
        address, { address = it }, Modifier.fillMaxWidth().testTag("sender address"), label = { Text(stringResource(R.string.address)) },
        isError = model.error != null, singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email),
    )
    val error = model.error
    if (error != null) Text(stringResource(error), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = clearColors.error)
    Button({ model.save(identity?.id ?: NEW, name, address, onDone) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.save)) }
    more()
}

@Composable
fun NameField(name: String, onChange: (String) -> Unit) = OutlinedTextField(
    name, onChange, Modifier.fillMaxWidth().testTag("name"), label = { Text(stringResource(R.string.your_name)) },
    supportingText = { Text(stringResource(R.string.your_name_detail)) }, singleLine = true,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
)
