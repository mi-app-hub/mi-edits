// Material 3 Expressive building blocks shared across screens.
package com.jlees.miedits.ui.common


import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** M3 dialog container: surfaceContainerHigh, extra-large (28dp) corners, 24dp padding, headline title, end-aligned actions. */
@Composable
fun DialogCard(
    title: String?,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ui = LocalUi.current
    Surface(
        modifier = Modifier.padding(horizontal = 24.dp).widthIn(min = 280.dp, max = 560.dp).blockTouches(),
        shape = MaterialTheme.shapes.extraLarge,
        color = ui.cs.surfaceContainerHigh,
        tonalElevation = 6.dp,
    ) {
        // title and actions stay put; the content between them shrinks and scrolls when space is short (keyboard open)
        // text buttons carry their own 48dp touch height, so the actions row sits close and the card's bottom padding is small
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = if (actions != null) 12.dp else 24.dp)) {
            if (title != null) Txt(title, 24f, ui.cs.onSurface, ui.regular, Modifier.padding(bottom = 16.dp).asHeading(), scaled = false)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), content = content)
            // (two actions at either side, one at the end: mi. Edits, the user, 2026-12-17)
            if (actions != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = EdgesOrEnd, content = actions)
        }
    }
}

/** A dialog's actions: one at the end; two or more spread to its edges. */
private val EdgesOrEnd = object : Arrangement.Horizontal {
    override fun androidx.compose.ui.unit.Density.arrange(totalSize: Int, sizes: IntArray, layoutDirection: androidx.compose.ui.unit.LayoutDirection, outPositions: IntArray) =
        with(if (sizes.size < 2) Arrangement.End else Arrangement.SpaceBetween) { arrange(totalSize, sizes, layoutDirection, outPositions) }
}

/**
 * A dialog's action, with a ground of its own (never bare text, the user, 2026-12-17): tonal, or filled in the accent for
 * the [main] one (Save, the confirm); [destructive] in the error's colours.
 */
@Composable
fun DialogAction(text: String, destructive: Boolean = false, main: Boolean = false, onClick: () -> Unit) {
    val cs = LocalUi.current.cs
    val style = MaterialTheme.typography.labelLarge
    if (main) androidx.compose.material3.Button(onClick, colors = androidx.compose.material3.ButtonDefaults.buttonColors(
        containerColor = if (destructive) cs.error else cs.primary, contentColor = if (destructive) cs.onError else cs.onPrimary)) {
        Text(text, style = style, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2)
    } else SoftButton(onClick, danger = destructive) {
        Text(text, color = if (destructive) cs.onErrorContainer else cs.onSecondaryContainer, style = style, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2)
    }
}

/**
 * A button with a ground of its own, in place of bare text (the user, 2026-12-17): the tonal container (the error's when
 * [danger]), round, compact enough for a panel's header.
 */
@Composable
fun SoftButton(onClick: () -> Unit, modifier: Modifier = Modifier, danger: Boolean = false, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val cs = LocalUi.current.cs
    androidx.compose.material3.FilledTonalButton(onClick, modifier, enabled = enabled,
        colors = if (danger) androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = cs.errorContainer, contentColor = cs.onErrorContainer)
            else androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp), content = content)
}

/** A connected group's button [i] of [last]+1: rounded on the outside ends only. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun connectedShapes(i: Int, last: Int) = when (i) {
    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
    last -> ButtonGroupDefaults.connectedTrailingButtonShapes()
    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
}

/** Expressive connected button group (single choice). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConnectedChoice(options: List<Pair<String, String>>, value: String, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, (v, label) ->
            ToggleButton(
                checked = v == value,
                onCheckedChange = { onPick(v) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes = connectedShapes(i, options.lastIndex),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            ) {
                // a long choice pans where that's on, else ends in "…"
                val pan = LocalPan.current && !ReducedMotion.on
                Text(label, if (pan) Modifier.panIfLong() else Modifier, maxLines = 1, softWrap = !pan,
                    overflow = if (pan) androidx.compose.ui.text.style.TextOverflow.Clip else androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
