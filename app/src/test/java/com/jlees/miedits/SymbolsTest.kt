package com.jlees.miedits

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every icon the code names is one of the bundled symbols: an unknown name draws nothing (`Sym` returns quietly), as
 * Suggest a Feature's "star" did.
 */
class SymbolsTest {
    private val root = File("src/main/java/com/jlees/miedits").takeIf { it.exists() } ?: File("app/src/main/java/com/jlees/miedits")

    @Test fun everyIconNamedIsBundled() {
        val bundled = Regex(""""([a-z_0-9]+)" to R\.drawable""").findAll(File(root, "ui/common/Symbols.kt").readText()).map { it.groupValues[1] }.toSet()
        // icon-first calls, and the icon argument of the enums and presets that carry one
        val calls = Regex("""\b(?:Sym|MenuRow|PillTool|PanelAction|SpotStart|RoundIconButton|LinkItem|Item|ExpandItem|ChoiceItem|SwitchItem|ChoiceRow|EmptyState|EdgeButton)\(\s*"([a-z_0-9]+)"""")
        val enums = Regex("""\b(?:VIDEO|AUDIO|PHOTO|TEXT|STICKER|CUT|FADE|DISSOLVE|FADE_BLACK|FADE_WHITE|WIPE|SLIDE|CIRCLE|ZOOM|PIXELIZE|MUSIC|VOICE|DETACHED)\("[^"]*", "([a-z_0-9]+)"\)""")
        val presets = Regex("""SoundPreset\("[^"]+", "[^"]+", "([a-z_0-9]+)"""")
        val named = root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            val s = f.readText()
            (calls.findAll(s) + enums.findAll(s) + presets.findAll(s)).map { it.groupValues[1] to f.name }
        }.toList()
        val missing = named.filter { it.first !in bundled }
        assertTrue("not bundled: $missing", missing.isEmpty())
        assertTrue(named.size > 100)
    }
}
