package dev.droidtop.library

import dev.droidtop.library.GameIdentity.Subject
import dev.droidtop.library.GameIdentity.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Same game or not, on evidence (mytop-project/tracker#988: unrelated games that share a title must not merge;
 * #133 and #745: true duplicates must). Only SAME may merge.
 */
class GameIdentityTest {
    private fun verdict(a: Subject, b: Subject) = GameIdentity.compare(a, b)

    @Test
    fun `a PC game, its verified alternate source and a console game of the same title`() {
        val installed = Subject("Bare Witness", platform = "Windows", year = 2022)
        val source = Subject("Bare Witness (Windows)", year = 2022)
        val console = Subject("Bare Witness", platform = "PS2", year = 2004)
        assertEquals(Verdict.SAME, verdict(installed, source))
        assertEquals(Verdict.DIFFERENT, verdict(installed, console))
        assertEquals(Verdict.DIFFERENT, verdict(source, console))
        assertEquals(listOf(listOf(0, 1), listOf(2)), GameIdentity.groups(listOf(installed, source, console)))
    }

    @Test
    fun `the same title with no platform on one side is only unconfirmed`() {
        assertEquals(Verdict.UNCONFIRMED, verdict(Subject("Doom", "pc"), Subject("DOOM")))
        assertEquals(Verdict.UNCONFIRMED, verdict(Subject("Doom"), Subject("Doom")))
    }

    @Test
    fun `a remake sharing a title is another game, found by its year`() {
        assertEquals(Verdict.DIFFERENT, verdict(Subject("DOOM (MS-DOS)", year = 1993), Subject("DOOM", "Windows", year = 2016)))
        assertEquals(Verdict.DIFFERENT, verdict(Subject("Doom - The Roguelike", "pc", 2005), Subject("DOOM", "pc", 1993)))
    }

    @Test
    fun `roman numerals, platform tags and a missing subtitle`() {
        val a = Subject("Doom 2 (MS-DOS)", year = 1994)
        val b = Subject("Doom II: Hell on Earth", "pc", 1994)
        assertEquals("doom-2", GameIdentity.facts(a).core)
        assertEquals("doom-2", GameIdentity.facts(b).core)
        assertEquals("pc", GameIdentity.facts(a).platform)
        // A subtitle on one side only is confirmed by the same platform and year.
        assertEquals(Verdict.SAME, verdict(a, b))
        // Without a year it is not.
        assertEquals(Verdict.UNCONFIRMED, verdict(Subject("Doom 2 (MS-DOS)"), b.copy(year = null)))
    }

    @Test
    fun `numerals are not read at the start of a title or as a bare V or X`() {
        assertEquals("i-am-alive", GameIdentity.facts(Subject("I Am Alive")).core)
        assertEquals(Verdict.DIFFERENT, verdict(Subject("Mega Man X", "pc"), Subject("Mega Man 10", "pc")))
        assertEquals(Verdict.SAME, verdict(Subject("Final Fantasy VII", "pc"), Subject("Final Fantasy 7", "Windows")))
    }

    @Test
    fun `two different subtitles are two games`() {
        assertEquals(Verdict.DIFFERENT, verdict(Subject("Zelda: Link's Awakening", "switch"), Subject("Zelda: Ocarina of Time", "switch")))
        assertEquals(Verdict.DIFFERENT, verdict(Subject("Doom 3", "pc"), Subject("Doom 2", "pc")))
    }

    @Test
    fun `an edition is the same game but not the same thing`() {
        assertEquals(Verdict.EDITION, verdict(Subject("Fable Anniversary Edition", "pc"), Subject("Fable", "pc")))
        assertEquals(Verdict.EDITION, verdict(Subject("DOOM Remastered", "pc"), Subject("Doom", "pc")))
        assertEquals(Verdict.SAME, verdict(Subject("Skyrim Remastered", "pc"), Subject("Skyrim (Remastered) [Windows]")))
        // A trailing word that is part of the title stays: Pokémon Gold is not an edition of Pokémon.
        assertEquals("pokemon-gold", GameIdentity.facts(Subject("Pokémon Gold")).core)
    }

    @Test
    fun `a store id settles it either way`() {
        assertEquals(Verdict.SAME, verdict(Subject("Portal", ids = setOf("steam:400")), Subject("Portal: Complete", "ps3", ids = setOf("steam:400", "gog:1"))))
        assertEquals(Verdict.DIFFERENT, verdict(Subject("Portal", "pc", ids = setOf("steam:400")), Subject("Portal", "pc", ids = setOf("steam:620"))))
        assertEquals(Verdict.UNCONFIRMED, verdict(Subject("Portal", ids = setOf("steam:400")), Subject("Portal", ids = setOf("gog:9"))))
    }

    @Test
    fun `titles with no Latin letters still compare with themselves`() {
        assertEquals(Verdict.SAME, verdict(Subject("ドキドキ文芸部", "pc"), Subject("ドキドキ文芸部", "Windows")))
        assertEquals(Verdict.DIFFERENT, verdict(Subject("ドキドキ文芸部", "pc"), Subject("東方紅魔郷", "pc")))
    }

    @Test
    fun `an ampersand reads as and, and the PC names search used are PC`() {
        assertEquals(Verdict.SAME, verdict(Subject("Love & Sex: Second Base", "Windows PC"), Subject("Love and Sex: Second Base", "pc")))
    }

    @Test
    fun `rows are grouped in the order they first appear, whatever their titles`() {
        val subjects = listOf(
            Subject("Sonic", "pc"),
            Subject("Doom", "pc"),
            Subject("Sonic", "Windows"),
            Subject("Doom", "SNES"),
            Subject("Doom", "Windows"),
        )
        assertEquals(listOf(listOf(0, 2), listOf(1, 4), listOf(3)), GameIdentity.groups(subjects))
    }

    @Test
    fun `a row is never chained through a record that only resembles its members`() {
        val subjects = listOf(
            Subject("Doom", "pc", 1993),
            Subject("Doom", null, null),
            Subject("DOOM", "pc", 1993),
        )
        // The second is unconfirmed against both, so it neither joins the first row nor bridges the others.
        assertEquals(listOf(listOf(0, 2), listOf(1)), GameIdentity.groups(subjects))
    }
}
