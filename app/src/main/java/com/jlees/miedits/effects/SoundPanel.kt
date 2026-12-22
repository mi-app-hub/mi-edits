// A sound's effects, shared by everything that edits sound (a video clip's own sound, a sound on a lane, a video over
// the video, the audio editor's clips and its whole sound), laid out as Adjust is (the user, 2026-12-16: an effect and
// how much of it, not a mixing desk): the groups as chips, each group's effects as a row of square tiles (a look's), and
// the chosen one's Amount under them. It only reports changes; each editor decides where the effects live.
package com.jlees.miedits.effects

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import com.jlees.miedits.ui.common.*

/** A clip's or sound's fades (ms; [maxMs] the most each can be), shown as two more effects in Boost & Cut. */
class SoundFades(val inMs: Long, val outMs: Long, val maxMs: Long, val set: (inMs: Long, outMs: Long) -> Unit)

private const val FADE_IN = "fade_in"; private const val FADE_OUT = "fade_out"

@Composable
fun SoundPanel(saved: SoundFx, onChange: (SoundFx) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, fades: SoundFades? = null) {
    val ui = LocalUi.current
    // (an effect from before shown as today's, sounding the same: what's changed here is saved that way)
    val fx = saved.upgraded()
    // several at once (the user, 2026-12-17): the one picked is set below; each one on is ringed, as the photo editor's
    var pickedKey by rememberSaveable { mutableStateOf(SOUND_PRESETS.firstOrNull { fx.isOn(it) }?.key) }
    val picked = SOUND_PRESETS.firstOrNull { it.key == pickedKey }
    var group by rememberSaveable { mutableStateOf(picked?.group ?: if (pickedKey == FADE_IN || pickedKey == FADE_OUT) SoundGroup.BOOST else SoundGroup.CLEAN) }
    Column(modifier.fillMaxWidth()) {
        Chips(SoundGroup.entries.map { it.label }, group.ordinal, Modifier.padding(bottom = 8.dp)) { group = SoundGroup.entries[it] }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // None: every effect off
            SquareTile("None", "block", picked = fx.isNone, on = false, none = true) { if (!fx.isNone) { onChange(SoundFx()); pickedKey = null; onDone() } }
            NoneDivider(Modifier.fillMaxHeight().padding(top = 8.dp, bottom = 24.dp))
            SOUND_PRESETS.filter { it.group == group }.forEach { p ->
                SquareTile(p.name, p.icon, picked = p == picked, on = fx.isOn(p)) {
                    pickedKey = p.key
                    // (picked when off: on, from where it starts, to be set from there)
                    if (!fx.isOn(p)) { onChange(fx.turnedOn(p)); onDone() }
                }
            }
            // its fades, with more or less of something (the user, 2026-12-17: not rows of their own)
            if (group == SoundGroup.BOOST && fades != null) {
                SquareTile("Fade In", "volume_up", picked = pickedKey == FADE_IN, on = fades.inMs > 0) { pickedKey = FADE_IN }
                SquareTile("Fade Out", "volume_down", picked = pickedKey == FADE_OUT, on = fades.outMs > 0) { pickedKey = FADE_OUT }
            }
        }
        if (fades != null && (pickedKey == FADE_IN || pickedKey == FADE_OUT)) {
            val max = (fades.maxMs / 1000f).coerceAtLeast(0.1f)
            val inFade = pickedKey == FADE_IN
            LookSlider(if (inFade) "Fade In" else "Fade Out", ((if (inFade) fades.inMs else fades.outMs) / 1000f).coerceAtMost(max), 0f..max,
                format = { "${com.jlees.miedits.export.n(Math.round(it * 10) / 10.0)}s" }, onDone = onDone) { v ->
                val ms = Math.round(v * 10) * 100L
                if (inFade) fades.set(ms, fades.outMs) else fades.set(fades.inMs, ms)
            }
        }
        if (picked != null) {
            // its own sliders (Pitch, Wobble, Bass, Treble), else how much of it
            if (picked.controls.isNotEmpty()) picked.controls.forEach { c ->
                LookSlider(c.label, c.get(fx), c.range, stops = c.stops, format = c.format, default = c.default, onDone = onDone) { onChange(c.set(fx, it)) }
            } else LookSlider("Amount", fx.amountOf(picked), 0f..1f, onDone = onDone) { onChange(fx.withAmount(picked, it)) }
        }
        // (what the preview can't play live: ffmpeg's own filters, SoundEffects.kt)
        val r = fx.resolved()
        val later = listOfNotNull(if (r.denoise > 0f) "noise reduction" else null, if (r.reverb > 0f) "room" else null)
        if (later.isNotEmpty()) Txt("Its " + later.joinToString(" and ") + (if (later.size > 1) " are" else " is") + " heard in the export.", 12f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(start = 4.dp, top = 6.dp))
        if (fx.fromBefore()) Txt("It also has sound settings from before. None clears them.", 12f, ui.cs.onSurfaceVariant, ui.regular, Modifier.padding(start = 4.dp, top = 6.dp))
    }
}

/**
 * An effect as a look's tile (LooksPage): a square with its icon and its name under; [picked] (the one set below)
 * filled in the accent's container, [on] ringed in the accent, as the photo editor's settings.
 */
@Composable
fun SquareTile(name: String, icon: String, picked: Boolean, on: Boolean, none: Boolean = false,
               /** What [on] is called to a screen reader ("on" for an effect; Crop's tools say "changed"). */
               onWord: String = "on", onClick: () -> Unit) {
    val ui = LocalUi.current
    val bg by animateColorAsState(if (picked && !none) ui.cs.primaryContainer else ui.cs.surfaceContainerHighest, label = "tile")
    val ring = if (on || (picked && none)) 3.dp else 0.dp
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(16.dp)).touchable(onClick = onClick)
            // (a button to a screen reader, as it is: the audit 2026-12-20)
            .semantics(mergeDescendants = true) { role = androidx.compose.ui.semantics.Role.Button; contentDescription = name + (if (on) ", $onWord" else "") + (if (picked) ", chosen" else "") }.padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(68.dp).clip(RoundedCornerShape(14.dp)).background(bg).then(if (ring > 0.dp) Modifier.border(ring, ui.cs.primary, RoundedCornerShape(14.dp)) else Modifier), contentAlignment = Alignment.Center) {
            if (none) Box(Modifier.fillMaxSize().padding(ring).clip(RoundedCornerShape(11.dp)).background(Color.Black.copy(alpha = 0.35f)))
            Sym(icon, 26f, when { none -> Color.White; picked -> ui.cs.onPrimaryContainer; on -> ui.cs.primary; else -> ui.cs.onSurfaceVariant })
        }
        Txt(name, 12f, if (picked || on) ui.cs.primary else ui.cs.onSurfaceVariant, if (picked || on) ui.bold else ui.semibold, Modifier.padding(top = 4.dp), maxLines = 2, align = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 14f)
    }
}
