package eu.clearmail.app.ui.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.ai.AiChoice
import eu.clearmail.app.ai.AiModel
import eu.clearmail.app.ai.AiModels
import eu.clearmail.app.ai.AiProblem
import eu.clearmail.app.ai.AiProvider
import eu.clearmail.app.ai.AiServer
import eu.clearmail.app.ai.AiTask
import eu.clearmail.app.ai.ownServer
import eu.clearmail.app.ui.setup.withoutLineBreaks
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

enum class AiField { ADDRESS, MODEL }

/** [server]: not saved yet, waits for its model. Null: the one that is set up. [models] null: they are on their way, or there is a [problem]. */
class ModelPicker(val server: AiServer?, val models: List<AiModel>?, val problem: AiProblem? = null)

/** Nothing is saved before the provider has accepted the key. Asking for the models costs nothing and sends no mail. */
class AiViewModel(private val graph: Graph) : ViewModel() {
    val key = TextFieldState()
    val address = TextFieldState()
    val ownModel = TextFieldState()

    var ready by mutableStateOf(false)
        private set
    var choice by mutableStateOf<AiChoice?>(null)
        private set
    var hasKey by mutableStateOf(false)
        private set
    var provider by mutableStateOf(AiProvider.CLAUDE)
        private set
    var checking by mutableStateOf(false)
        private set
    var problem by mutableStateOf<AiProblem?>(null)
        private set

    /** The field that has to be filled in. */
    var missing by mutableStateOf<AiField?>(null)
        private set
    var picker by mutableStateOf<ModelPicker?>(null)
        private set
    private var names by mutableStateOf<Map<String, String>>(emptyMap())
    private var loading: Job? = null

    init {
        viewModelScope.launch {
            graph.aiSettings.choice.collect {
                hasKey = graph.aiSettings.server()?.key != null
                choice = it
                if (!ready && it != null) {
                    provider = it.provider
                    if (it.provider == AiProvider.OWN) {
                        address.setTextAndPlaceCursorAtEnd(it.baseUrl)
                        ownModel.setTextAndPlaceCursorAtEnd(it.model)
                    }
                }
                ready = true
            }
        }
    }

    private fun target(): String? = provider.baseUrl ?: ownServer(address.text.toString())

    /** What is set up, if the fields above show the same address. */
    val shown: AiChoice? get() = choice?.takeIf { it.provider == provider && it.baseUrl == target() }

    fun modelName(id: String) = names[id] ?: id

    fun changeProvider(to: AiProvider) {
        if (checking || to == provider) return
        // A key goes only to the provider it was entered for.
        key.clearText()
        problem = null
        missing = null
        provider = to
    }

    fun check() {
        if (checking) return
        problem = null
        missing = null
        val provider = provider
        val url = target()
        if (url == null) {
            missing = AiField.ADDRESS
            return
        }
        val typed = key.text.withoutLineBreaks().trim()
        checking = true
        viewModelScope.launch {
            val now = graph.aiSettings.choice.first()?.takeIf { it.provider == provider && it.baseUrl == url }
            val server = AiServer(provider, url, typed.ifEmpty { if (now == null) null else graph.aiSettings.server()?.key })
            val own = ownModel.text.toString().trim().takeIf { provider == AiProvider.OWN && it.isNotEmpty() }
            when (val found = graph.ai.models(server)) {
                is AiModels.Failed -> when {
                    // Not every server of one's own has a list.
                    provider != AiProvider.OWN || found.problem != AiProblem.MODEL -> problem = found.problem
                    own == null -> missing = AiField.MODEL
                    else -> save(server, own)
                }
                is AiModels.Found -> {
                    remember(found.models)
                    val ids = found.models.map { it.id }
                    val model = own ?: listOf(now?.model, provider.preferredModel).firstOrNull { it in ids }
                    when {
                        model != null -> save(server, model)
                        ids.isNotEmpty() -> picker = ModelPicker(server, found.models)
                        provider == AiProvider.OWN -> missing = AiField.MODEL
                        else -> problem = AiProblem.PROVIDER
                    }
                }
            }
            checking = false
        }
    }

    private suspend fun save(server: AiServer, model: String) {
        // Goes on when the screen closes, so that nothing is left half saved.
        graph.scope.launch { graph.aiSettings.save(server, model) }.join()
        key.clearText()
        showModel(server.provider, model)
    }

    private fun showModel(provider: AiProvider, model: String) {
        if (provider == AiProvider.OWN) ownModel.setTextAndPlaceCursorAtEnd(model)
    }

    private fun remember(models: List<AiModel>) {
        names = models.associate { it.id to it.name }
    }

    fun openModels() {
        picker = ModelPicker(null, null)
        loading = viewModelScope.launch {
            val server = graph.aiSettings.server()
            picker = when (val found = if (server == null) AiModels.Failed(AiProblem.KEY) else graph.ai.models(server)) {
                is AiModels.Failed -> ModelPicker(null, null, found.problem)
                is AiModels.Found -> {
                    remember(found.models)
                    ModelPicker(null, found.models)
                }
            }
        }
    }

    fun closeModels() {
        loading?.cancel()
        picker = null
    }

    fun chooseModel(model: AiModel) {
        val server = picker?.server
        val provider = server?.provider ?: provider
        closeModels()
        viewModelScope.launch {
            if (server != null) return@launch save(server, model.id)
            graph.aiSettings.setModel(model.id)
            showModel(provider, model.id)
        }
    }

    fun setTask(task: AiTask, on: Boolean) {
        viewModelScope.launch { graph.aiSettings.setTask(task, on) }
    }

    fun remove() {
        graph.scope.launch { graph.aiSettings.remove() }
        key.clearText()
        problem = null
    }
}
