package eu.clearmail.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.ui.theme.clearColors

/** What the app sends where. It stands on the info page, so that it can be read without a connection. */
@Composable
fun YourData() = Column(Modifier.padding(bottom = 8.dp)) {
    SectionTitle(stringResource(R.string.your_data))
    Text(stringResource(R.string.your_data_text), Modifier.padding(horizontal = 16.dp), color = clearColors.body)
    Text(stringResource(R.string.ai_data_text), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = clearColors.body)
}
