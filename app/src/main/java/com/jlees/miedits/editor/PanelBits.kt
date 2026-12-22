// Small pieces the editor's panels share: an ⓘ that explains a setting when tapped (rather than lines of text under
// it: panels stay short, the user, 2026-12-15), and a section folded away under its name until it's wanted.
package com.jlees.miedits.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.jlees.miedits.ui.common.*

/** An ⓘ beside a setting: [text] in a small card when tapped. */
@Composable
fun InfoButton(title: String, text: String) {
    val ui = LocalUi.current
    var open by remember { mutableStateOf(false) }
    Box(
        Modifier.size(40.dp).clip(CircleShape).touchable { open = true }
            .semantics { contentDescription = "About $title"; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { Sym("info", 20f, ui.cs.onSurfaceVariant) }
    if (open) WindowModal({ open = false }) {
        DialogCard(title, actions = { DialogAction("Got It", main = true) { open = false } }) {
            Txt(text, 14f, ui.cs.onSurfaceVariant, ui.regular, lineHeight = 20f)
        }
    }
}

/** A panel's title, with an ⓘ ([info]) and whatever goes at its end (Reset, Delete). */
@Composable
fun PanelHeader(text: String, info: String? = null, trailing: (@Composable () -> Unit)? = null) {
    val ui = LocalUi.current
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(text, 16f, ui.cs.onSurface, ui.bold, Modifier.asHeading(), maxLines = 1)
        if (info != null) InfoButton(text, info)
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

