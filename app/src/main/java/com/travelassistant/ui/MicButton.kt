package com.travelassistant.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.travelassistant.R

/** Opens the talking screen and starts a conversation. */
val LocalTalk = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun MicButton(modifier: Modifier = Modifier) {
    Surface(
        onClick = LocalTalk.current,
        modifier = modifier.size(56.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.onSurface,
        contentColor = MaterialTheme.colorScheme.surface,
    ) { Icon(painterResource(R.drawable.ic_mic), "Talk", Modifier.padding(14.dp)) }
}
