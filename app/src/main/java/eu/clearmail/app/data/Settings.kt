package eu.clearmail.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import eu.clearmail.app.ai.AiChoice
import eu.clearmail.app.ai.AiProvider
import eu.clearmail.app.ai.AiTask
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val SEPARATE_INBOXES = booleanPreferencesKey("separate_inboxes")

private val UNDO_SECONDS = intPreferencesKey("undo_seconds")
private val CONTACTS_DECLINED = booleanPreferencesKey("contacts_declined")
private val SWIPE_RIGHT = stringPreferencesKey("swipe_right")
private val SWIPE_LEFT = stringPreferencesKey("swipe_left")
private val NOTICES_ASKED = booleanPreferencesKey("notices_asked")
private val BACKGROUND_FETCH_AT = longPreferencesKey("background_fetch_at")
private val AI_PROVIDER = stringPreferencesKey("ai_provider")
private val AI_URL = stringPreferencesKey("ai_url")
private val AI_MODEL = stringPreferencesKey("ai_model")
private val AI_TASKS = stringSetPreferencesKey("ai_tasks")
private val AI_AGREED = booleanPreferencesKey("ai_agreed")
val undoChoices = listOf(0, 5, 10, 20, 30)
private const val UNDO_DEFAULT = 10

/** [ARCHIVE] and [DELETE] mean what the folder makes of them. */
enum class SwipeAction { ARCHIVE, DELETE, STAR, SEEN, NONE }

class Settings(private val store: DataStore<Preferences>) {
    val separateInboxes: Flow<Boolean> = store.data.map { it[SEPARATE_INBOXES] ?: false }

    /** How long a message can be taken back after "Send". */
    val undoSeconds: Flow<Int> = store.data.map { it[UNDO_SECONDS] ?: UNDO_DEFAULT }

    suspend fun setUndoSeconds(seconds: Int) {
        require(seconds in undoChoices)
        store.edit { it[UNDO_SECONDS] = seconds }
    }

    /** To the right of the screen, whatever the direction of the language. */
    val swipeRight: Flow<SwipeAction> = store.data.map { it.swipe(SWIPE_RIGHT, SwipeAction.ARCHIVE) }
    val swipeLeft: Flow<SwipeAction> = store.data.map { it.swipe(SWIPE_LEFT, SwipeAction.DELETE) }

    private fun Preferences.swipe(key: Preferences.Key<String>, default: SwipeAction) =
        this[key]?.let { name -> SwipeAction.entries.find { it.name == name } } ?: default

    suspend fun setSwipeRight(action: SwipeAction) {
        store.edit { it[SWIPE_RIGHT] = action.name }
    }

    suspend fun setSwipeLeft(action: SwipeAction) {
        store.edit { it[SWIPE_LEFT] = action.name }
    }

    /** When Android last let the app fetch on its own; null: never. */
    val backgroundFetchAt: Flow<Long?> = store.data.map { it[BACKGROUND_FETCH_AT] }

    suspend fun setBackgroundFetchAt(at: Long) {
        store.edit { it[BACKGROUND_FETCH_AT] = at }
    }

    /** Use [AiSettings][eu.clearmail.app.ai.AiSettings], which keeps it together with the key. Null: not set up. */
    val ai: Flow<AiChoice?> = store.data.map { stored ->
        AiChoice(
            provider = AiProvider.entries.find { it.name == stored[AI_PROVIDER] } ?: return@map null,
            baseUrl = stored[AI_URL] ?: return@map null,
            model = stored[AI_MODEL] ?: return@map null,
            tasks = AiTask.entries.filter { it.name in stored[AI_TASKS].orEmpty() }.toSet(),
            agreed = stored[AI_AGREED] ?: false,
        )
    }

    suspend fun setAi(choice: AiChoice?) {
        store.edit {
            for (key in listOf(AI_PROVIDER, AI_URL, AI_MODEL, AI_TASKS, AI_AGREED)) it.remove(key)
            if (choice == null) return@edit
            it[AI_PROVIDER] = choice.provider.name
            it[AI_URL] = choice.baseUrl
            it[AI_MODEL] = choice.model
            it[AI_TASKS] = choice.tasks.map(AiTask::name).toSet()
            it[AI_AGREED] = choice.agreed
        }
    }

    /** The user was asked whether clearmail may show notifications. */
    val noticesAsked: Flow<Boolean> = store.data.map { it[NOTICES_ASKED] ?: false }

    suspend fun setNoticesAsked() {
        store.edit { it[NOTICES_ASKED] = true }
    }

    /** The user was asked for the contacts and said no. */
    val contactsDeclined: Flow<Boolean> = store.data.map { it[CONTACTS_DECLINED] ?: false }

    suspend fun setContactsDeclined() {
        store.edit { it[CONTACTS_DECLINED] = true }
    }

    suspend fun setSeparateInboxes(on: Boolean) {
        store.edit { it[SEPARATE_INBOXES] = on }
    }
}
