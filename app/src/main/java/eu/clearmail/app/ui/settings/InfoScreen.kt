package eu.clearmail.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.clearmail.app.BuildConfig
import eu.clearmail.app.R
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.message.openLink
import eu.clearmail.app.ui.theme.clearColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SOURCE = "https://github.com/Unharmed1613/clearmail"

@Composable
fun InfoScreen(onBack: () -> Unit, onLicenses: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val noApp = stringResource(R.string.no_app_for_link)
    ScreenFrame(stringResource(R.string.about), onBack, snackbar) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), Modifier.padding(16.dp))
            SettingsRow(stringResource(R.string.source_visible), SOURCE) {
                if (!openLink(context, SOURCE)) scope.launch { snackbar.showSnackbar(noApp) }
            }
            SettingsRow(stringResource(R.string.licenses), onClick = onLicenses)
            SectionTitle(stringResource(R.string.your_data))
            Text(stringResource(R.string.your_data_text), Modifier.padding(horizontal = 16.dp), color = clearColors.body)
        }
    }
}

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val res = LocalResources.current
    val paragraphs by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) { res.openRawResource(R.raw.licenses).bufferedReader().use { it.readText() } }
            .split("\n\n").map(String::trim).filter(String::isNotEmpty)
    }
    ScreenFrame(stringResource(R.string.licenses), onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            items(paragraphs) { Text(it, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
