package dev.droidtop.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The one title fold (mytop-project/tracker#870): [TitleKeys.slug] is Lutris's `slugify`. Every expected value below is
 * what lutris/lutris `lutris/util/strings.py` `slugify` (master 4d9939e468de) returns for the same input.
 */
class TitleKeysTest {
    @Test
    fun `the slug is Lutris's, edge cases included`() {
        mapOf(
            "Being a DIK" to "being-a-dik",
            "BeingADIK" to "beingadik",
            "Assassin's Creed® II" to "assassins-creed-ii",
            "Pokémon: Red Version" to "pokemon-red-version",
            "foo_bar baz" to "foo_bar-baz",
            "  -- Hello --  World  " to "-hello-world",
            "Love & Sex: Second Base" to "love-sex-second-base",
            "Half-Life 2" to "half-life-2",
            "S.T.A.L.K.E.R." to "stalker",
            "café\tnoir" to "cafe-noir",
        ).forEach { (title, slug) -> assertEquals(title, slug, TitleKeys.slug(title)) }
    }

    @Test
    fun `a title with no Latin letters is the uuid5 Lutris gives it`() {
        assertEquals("eb63f7d1-d5d1-571f-8642-44e41fd745dc", TitleKeys.slug("ドキドキ文芸部"))
    }

    @Test
    fun `compact matches spaced and unspaced names in any script`() {
        assertEquals(TitleKeys.compact("SampleSE"), TitleKeys.compact("Sample SE"))
        assertEquals("pokemon", TitleKeys.compact("Pokémon"))
        assertEquals("ドキドキ文芸部", TitleKeys.compact("ドキドキ 文芸部!"))
    }

    @Test
    fun `the handheld's same game is never stricter than the cross-device key`() {
        // For these titles one key everywhere is one game here; the handheld also joins spellings that differ only in spacing.
        val names = listOf("Being a DIK", "BeingADik", "being a dik!", "GoodbyeEternity", "Goodbye Eternity",
            "Anomalous_Coffee_Machine_2", "Anomalous Coffee Machine 2", "ThiefofHearts", "Thief of Hearts", "Pokémon", "Pokemon")
        for (a in names) for (b in names) {
            if (TitleKeys.slug(a) == TitleKeys.slug(b)) assertEquals("$a / $b", true, GameNaming.sameGame(a, b))
        }
        assertEquals(true, GameNaming.sameGame("ThiefofHearts", "Thief of Hearts"))
        assertEquals(true, GameNaming.sameGame("ドキドキ文芸部", "ドキドキ 文芸部"))
    }

    @Test
    fun `a title with non-Latin letters keeps them apart in its key, the same as the computer's`() {
        // 106a6f80 is the first eight characters of Python's uuid5(NAMESPACE_URL, title); mytop-games' titles.rs agrees.
        assertEquals("ver18-106a6f80", TitleKeys.keySlug("新生活は妹ちゃんと!ver1.8"))
        assertEquals("ver18", TitleKeys.plainKeySlug("新生活は妹ちゃんと!ver1.8"))
        assertNotEquals(TitleKeys.keySlug("ver1.8"), TitleKeys.keySlug("新生活は妹ちゃんと!ver1.8"))
        // Latin titles, accents and ß included, and a title with nothing Latin, keep the keys they have.
        assertEquals("being-a-dik", TitleKeys.keySlug("Being a DIK"))
        assertEquals("strae", TitleKeys.keySlug("Straße"))
        assertNull(TitleKeys.plainKeySlug("Straße"))
        assertEquals(TitleKeys.slug("ドキドキ文芸部"), TitleKeys.keySlug("ドキドキ文芸部"))
    }
}
