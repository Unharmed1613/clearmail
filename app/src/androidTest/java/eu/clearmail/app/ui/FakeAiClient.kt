package eu.clearmail.app.ui

import eu.clearmail.app.ai.AiAnswer
import eu.clearmail.app.ai.AiClient
import eu.clearmail.app.ai.AiModel
import eu.clearmail.app.ai.AiModels
import eu.clearmail.app.ai.AiPrompt
import eu.clearmail.app.ai.AiServer
import java.util.concurrent.CopyOnWriteArrayList

/** An invented provider. Tests never ask a real one. */
class FakeAiClient : AiClient {
    class Written(val server: AiServer, val model: String, val prompt: AiPrompt)

    val asked = CopyOnWriteArrayList<AiServer>()
    val written = CopyOnWriteArrayList<Written>()
    var models: suspend (AiServer) -> AiModels = { AiModels.Found(listOf(AiModel("claude-opus-5-6", "Claude Opus 5.6"), AiModel("other", "Other"))) }
    var answer: suspend () -> AiAnswer = { AiAnswer.Text("Suggested text", cut = false) }

    override suspend fun models(server: AiServer): AiModels {
        asked += server
        return models.invoke(server)
    }

    override suspend fun write(server: AiServer, model: String, prompt: AiPrompt): AiAnswer {
        written += Written(server, model, prompt)
        return answer()
    }
}
