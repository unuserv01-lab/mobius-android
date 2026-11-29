package com.mobius.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * v8.7 — front-page Terms of Use (English only, Tuan's order).
 *
 * Shown on FIRST RUN, before the permission onboarding ([OnboardingScreen]):
 * no permission is requested — and no permission screen is reachable — until
 * the user taps "Agree and Continue". The short version is shown first; the
 * full terms open in place via "Read full terms". There is no way past this
 * screen except agreeing: declining means not installing / not proceeding
 * (the TOS itself says so, section 1 of the full text).
 *
 * All text colors are EXPLICIT onSurface (see the 27 Nov 2026 bubble
 * black-text bug: a bare Text() in this dark theme can fall back to black).
 * The TOS text itself lives in [TosText] (pure Kotlin, unit-tested) — not in
 * [MobiusStrings], which already has 282 constructor parameters.
 */
@Composable
fun TosScreen(onAgree: () -> Unit) {
    var showFull by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text(
            text = "MOBIUS",
            style = MaterialTheme.typography.headlineMedium.copy(brush = MobiusGradientBrush),
        )
        // v8.9 — teks TOS bisa diseleksi/di-copy.
        SelectionContainer {
            Text(
                text = if (showFull) TosText.FULL else TosText.SHORT,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        TextButton(
            onClick = { showFull = !showFull },
            modifier = Modifier.padding(top = 8.dp),
        ) {
            Text(
                text = if (showFull) "Hide full terms" else "Read full terms",
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        GradientButton(
            onClick = onAgree,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 24.dp),
        ) { Text("Agree and Continue") }
    }
}
