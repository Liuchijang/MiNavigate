package com.minavigate.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.minavigate.app.ui.theme.LocalStatusColors
import com.minavigate.nav.Destination

/** Where to type a place, over [hint] while empty; to be put in a Box. Shared by Home and the map. */
@Composable
fun PlaceField(query: String, hint: String, onQuery: (String) -> Unit, onSearch: () -> Unit) {
    // Dropping focus is what hides the keyboard.
    val focus = LocalFocusManager.current
    if (query.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    BasicTextField(
        query,
        onValueChange = onQuery,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(LocalStatusColors.current.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch(); focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** One place found: its name, and under it where that is. */
@Composable
fun PlaceRow(d: Destination, padding: PaddingValues, onPick: () -> Unit) {
    val focus = LocalFocusManager.current
    val parts = d.name.split(" · ", limit = 2)
    Column(Modifier.fillMaxWidth().clickable { focus.clearFocus(); onPick() }.padding(padding)) {
        Text(parts[0], style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (parts.size > 1) Text(parts[1], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
