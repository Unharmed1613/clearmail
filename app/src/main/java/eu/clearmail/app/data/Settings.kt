package eu.clearmail.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val SEPARATE_INBOXES = booleanPreferencesKey("separate_inboxes")

class Settings(private val store: DataStore<Preferences>) {
    val separateInboxes: Flow<Boolean> = store.data.map { it[SEPARATE_INBOXES] ?: false }

    suspend fun setSeparateInboxes(on: Boolean) {
        store.edit { it[SEPARATE_INBOXES] = on }
    }
}
