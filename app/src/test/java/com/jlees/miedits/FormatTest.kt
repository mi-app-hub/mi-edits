package com.jlees.miedits

import com.jlees.miedits.data.*
import com.jlees.miedits.effects.Band
import com.jlees.miedits.effects.BorderFill
import com.jlees.miedits.effects.EqBand
import com.jlees.miedits.effects.MaskKind
import com.jlees.miedits.export.n
import com.jlees.miedits.logic.colorName
import com.jlees.miedits.projects.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * The saved format is the contract (CLAUDE.md §2): enums keep their saved names, and lists stored by position keep
 * their order. A rename or a reorder here would quietly change everyone's projects and settings.
 */
class FormatTest {
    private inline fun <reified E : Enum<E>> saved(): List<String> =
        enumValues<E>().map { Json.encodeToString(serializer<E>() as KSerializer<E>, it).trim('"') }

    @Test fun enumsKeepTheirSavedNames() {
        assertEquals(listOf("video", "audio", "photo"), saved<Kind>())
        assertEquals(listOf("9:16", "1:1", "4:5", "16:9", "original"), saved<Aspect>())
        assertEquals(listOf("cut", "fade", "dissolve", "fade_black", "fade_white", "wipe", "slide", "circle", "zoom", "pixelize"), saved<TransitionKind>())
        assertEquals(listOf("music", "voice", "detached"), saved<AudioKind>())
        assertEquals(listOf("black", "blur", "color"), saved<BackdropKind>())
        assertEquals(listOf("text", "sticker", "photo", "video"), saved<OverlayKind>())
        assertEquals(listOf("none", "fade", "rise", "slide", "zoom"), saved<OverlayAnim>())
        assertEquals(listOf("none", "rounded", "circle"), saved<OverlayShape>())
        assertEquals(listOf("sans", "serif", "mono", "round", "condensed"), saved<OverlayFont>())
        assertEquals(listOf("none", "shadow", "box", "soft"), saved<TextBack>())
        assertEquals(listOf("color", "blur", "mirror"), saved<BorderFill>())
        assertEquals(listOf("linear", "radial", "brush", "subject"), saved<MaskKind>())
        assertEquals(listOf("light", "dark", "system"), saved<ThemeMode>())
        assertEquals(listOf("cards", "table"), saved<ListStyle>())
        assertEquals(listOf("compact", "normal", "airy"), saved<Spacing>())
        assertEquals(listOf("sans_flex", "rounded", "system"), saved<AppFont>())
        assertEquals(listOf("grid", "list"), saved<ProjectsLayout>())
        assertEquals(listOf("projects", "gallery"), saved<HomeView>())
        assertEquals(listOf("large", "medium", "small"), saved<GalleryGrid>())
        assertEquals(listOf("taken", "exported"), saved<EditedDate>())
        assertEquals(listOf("settings", "projects", "trash"), saved<PanArea>())
        assertEquals(listOf("week", "month", "quarter"), saved<KeepDeleted>())
        assertEquals(listOf("gallery", "folder", "ask"), saved<SaveTo>())
        assertEquals(listOf("dark", "light"), saved<AppIconStyle>())
    }

    @Test fun bandsKeepTheirOrder() {
        // a look's colour bands and a sound's EQ are saved as lists by position
        assertEquals(listOf("RED", "ORANGE", "YELLOW", "GREEN", "AQUA", "BLUE", "PURPLE", "MAGENTA"), Band.entries.map { it.name })
        assertEquals(listOf(80, 300, 1000, 3500, 10000), EqBand.entries.map { it.hz })
    }

    @Test fun numbersAndClocksIgnoreThePhonesLanguage() {
        val was = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("1.5", n(1.5)) // never "1,5": ffmpeg would read two numbers
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("1:02:03", clock(3_723_000))
            assertEquals("0:07.4", clockTenths(7_400)) // never Arabic digits before the point and Latin after
        } finally { Locale.setDefault(was) }
    }

    @Test fun swatchesAreNamedForScreenReaders() {
        assertEquals("White", colorName(0xFFFFFFFF))
        assertEquals("Black", colorName(0xFF000000))
        assertEquals("Red", colorName(0xFFFF3B30))
        assertEquals("Blue", colorName(0xFF3D9BFF))
        assertEquals("Gray", colorName(0xFF8E8E93))
    }
}
