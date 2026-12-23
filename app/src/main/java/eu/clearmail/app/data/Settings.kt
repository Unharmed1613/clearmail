package eu.clearmail.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val SEPARATE_INBOXES = booleanPreferencesKey("separate_inboxes")

private val UNDO_SECONDS = intPreferencesKey("undo_seconds")
val undoChoices = listOf(0, 5, 10, 20, 30)
private const val UNDO_DEFAULT = 10

class Settings(private val store: DataStore<Preferences>) {
    val separateInboxes: Flow<Boolean> = store.data.map { it[SEPARATE_INBOXES] ?: false }

    /** How long a message can be taken back after "Send". */
    val undoSeconds: Flow<Int> = store.data.map { it[UNDO_SECONDS] ?: UNDO_DEFAULT }

    suspend fun setUndoSeconds(seconds: Int) {
        require(seconds in undoChoices)
        store.edit { it[UNDO_SECONDS] = seconds }
    }

    suspend fun setSeparateInboxes(on: Boolean) {
        store.edit { it[SEPARATE_INBOXES] = on }
    }
}
