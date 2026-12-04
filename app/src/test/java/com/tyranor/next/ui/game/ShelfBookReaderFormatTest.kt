package com.tyranor.next.ui.game

import com.tyranor.next.core.game.guide.GuideLocalized
import com.tyranor.next.core.game.guide.GuidePlaytime
import com.tyranor.next.core.game.guide.GuideRating
import com.tyranor.next.core.game.guide.GuideText
import com.tyranor.next.core.game.guide.WorkGuide
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShelfBookReaderFormatTest {
    @Test
    fun featuredRatingsPreferBangumiVndbEgsAndSkipTinySamples() {
        val ratings = listOf(
            GuideRating("nextmoe", 7.69, 2, null),
            GuideRating("howlongtobeat", 89.0, 14, null),
            GuideRating("vndb", 8.32, 1168, null),
            GuideRating("erogamescape", 82.0, 206, null),
            GuideRating("bangumi", 8.1, 1320, 334),
        )
        assertEquals(listOf("bangumi", "vndb", "erogamescape"), featuredRatings(ratings).map { it.source })
        assertEquals(listOf("howlongtobeat"), featuredRatings(ratings.take(2)).map { it.source })
    }

    @Test
    fun scoresKeepTheirOwnScale() {
        assertEquals("8.3", formatScore(8.32))
        assertEquals("8.1", formatScore(8.1))
        assertEquals("82", formatScore(82.0))
    }

    @Test
    fun releaseDateFollowsPrecision() {
        assertEquals("2015-04-17", formatReleaseDate("2015-04-17", "day"))
        assertEquals("2015-04", formatReleaseDate("2015-04-01", "month"))
        assertEquals("2015", formatReleaseDate("2015-01-01", "year"))
    }

    @Test
    fun playtimePrefersVndbWithEnoughVotes() {
        fun guide(vararg playtimes: GuidePlaytime) = WorkGuide(
            workId = "1", title = GuideLocalized(GuideText("x", "ja")), releaseDate = null, releasePrecision = null,
            releaseStatus = null, contentRating = null, companies = emptyList(), ratings = emptyList(),
            playtimes = playtimes.toList(), intros = emptyList(), tags = emptyList(), characters = emptyList(),
            credits = emptyList(), screenshots = emptyList(), relations = emptyList(), fetchedAt = 0L,
        )
        assertEquals(960, preferredPlaytime(guide(GuidePlaytime("erogamescape", 900, 0), GuidePlaytime("vndb", 960, 89))))
        assertEquals(555, preferredPlaytime(guide(GuidePlaytime("vndb", 960, 1), GuidePlaytime("howlongtobeat", 555, 4))))
        assertEquals(960, preferredPlaytime(guide(GuidePlaytime("vndb", 960, 1), GuidePlaytime("x", 30, 0))))
        assertNull(preferredPlaytime(guide()))
    }

    @Test
    fun longIntroShowsItsOpeningAndFoldsTheRest() {
        val short = introParagraphs("  一段。\n\n\n二段。  ")
        assertEquals(listOf("一段。", "二段。"), short)
        assertEquals(2, introLeadCount(short))
        val long = List(6) { "很长的一段简介文字。".repeat(6) }
        assertEquals(3, introLeadCount(long))
    }

    @Test
    fun aLongFirstParagraphGetsAPreviewWithoutSplittingSurrogatePairs() {
        assertNull(introFirstParagraphPreview("短简介。"))
        val start = "长".repeat(149)
        assertEquals(start + "…", introFirstParagraphPreview(start + "𠮷" + "字".repeat(300)))
    }

    @Test
    fun creditNamesDropAliasesAndDuplicates() {
        val names = listOf("MANYO(まにょっ、Little Wing、六浦館)", "MANYO", "スギナミキ（杉菜水姫）", "翡翠")
        assertEquals("MANYO、スギナミキ", creditNames(names, 2, "、"))
        assertEquals("MANYO, スギナミキ, 翡翠", creditNames(names, 5, ", "))
    }

    @Test
    fun introDropsSpacesAfterCjkPunctuation() {
        assertEquals(listOf("离她而去。她极力隐藏。Hello. World"), introParagraphs("离她而去。 她极力隐藏。 Hello. World"))
    }

    @Test
    fun noteTimeIsShortWithinTheSameYear() {
        val zone = java.time.ZoneId.systemDefault()
        val at = java.time.LocalDateTime.of(2026, 11, 28, 1, 29).atZone(zone).toInstant().toEpochMilli()
        val sameYear = java.time.LocalDateTime.of(2026, 12, 1, 0, 0).atZone(zone).toInstant().toEpochMilli()
        val nextYear = java.time.LocalDateTime.of(2027, 1, 2, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals("11-28 01:29", formatNoteTime(at, sameYear))
        assertEquals("2026-11-28", formatNoteTime(at, nextYear))
    }

    @Test
    fun cachedSourceDatePreservesLocaleCalendarAndZoneChanges() {
        val timestamp = Instant.parse("2026-11-28T01:29:00Z").toEpochMilli()
        val losAngeles = TimeZone.getTimeZone("America/Los_Angeles")
        val utc = TimeZone.getTimeZone("UTC")
        val thai = Locale.forLanguageTag("th-TH")
        val legacyThai = SimpleDateFormat("yyyy-MM-dd", thai).apply { timeZone = utc }.format(Date(timestamp))

        assertEquals("2026-11-27", formatShelfBookDate(timestamp, Locale.US, losAngeles))
        assertEquals("2026-11-28", formatShelfBookDate(timestamp, Locale.US, utc))
        assertEquals(legacyThai, formatShelfBookDate(timestamp, thai, utc))
        assertEquals("2026-11-27", formatShelfBookDate(timestamp, Locale.US, losAngeles))
        assertEquals("", formatShelfBookDate(0L, Locale.US, utc))
    }

    @Test
    fun birthdayFollowsTheLocalePattern() {
        assertEquals("1月6日", formatBirthday("01-06", java.util.Locale.SIMPLIFIED_CHINESE, "M月d日"))
        assertEquals("Jan 6", formatBirthday("01-06", java.util.Locale.ENGLISH, "MMM d"))
        assertNull(formatBirthday("13-40", java.util.Locale.ENGLISH, "MMM d"))
    }

    @Test
    fun histogramBucketsPrintWithoutTrailingZeros() {
        assertEquals("10", formatBucket(10.0))
        assertEquals("7.5", formatBucket(7.5))
    }

    @Test
    fun creditsPutDirectorsFirstAndVoicesLast() {
        val credits = listOf("voice-actor", "music", "x-unknown", "director", "other-staff", "scenario")
            .map { com.tyranor.next.core.game.guide.GuideCredit(it, it, listOf("a")) }
        assertEquals(
            listOf("director", "scenario", "music", "x-unknown", "other-staff", "voice-actor"),
            orderedCredits(credits).map { it.roleKey },
        )
    }

    @Test
    fun introChoicesKeepOneHumanVersionPerLanguage() {
        val intros = listOf(
            GuideText("en", "en"),
            GuideText("机翻", "zh-Hans", machine = true),
            GuideText("人工", "zh-Hans"),
            GuideText("日本語", "ja"),
        )
        val choices = introChoices(intros, listOf("zh-Hans", "zh"))
        assertEquals(listOf("zh-Hans", "en", "ja"), choices.map { it.lang })
        assertEquals("人工", choices.first().value)
    }

    @Test
    fun sparseDistributionsAreFilledOntoTheirScale() {
        fun rating(score: Double, vararg buckets: Pair<Int, Int>) = GuideRating(
            "x", score, 10, null,
            buckets.map { com.tyranor.next.core.game.guide.GuideBucket(it.first.toDouble(), it.second) },
        )
        val ten = filledDistribution(rating(8.6, 8 to 1, 9 to 4, 10 to 3))
        assertEquals((1..10).map { it.toDouble() }, ten.map { it.score })
        assertEquals(4, ten[8].count)
        val hundred = filledDistribution(rating(88.0, 60 to 1, 75 to 1, 100 to 6))
        assertEquals(21, hundred.size)
        assertEquals(6, hundred.last().count)
        val odd = rating(7.5, 7 to 1)
        assertEquals(1, filledDistribution(GuideRating("x", 7.5, 1, null, listOf(com.tyranor.next.core.game.guide.GuideBucket(7.5, 1)))).size)
        assertEquals(10, filledDistribution(odd).size)
    }

    @Test
    fun onlyGalgamesAreBrowsable() {
        assertEquals(true, browsableMedium("galgame"))
        assertEquals(true, browsableMedium(""))
        assertEquals(false, browsableMedium("anime"))
    }

    @Test
    fun characterNamesFollowTheInterfaceLanguage() {
        val name = GuideLocalized(
            GuideText("ダリア バスキア", "ja"),
            mapOf(
                "ja" to GuideText("Dalia Basquiat", "ja"),
                "zh-Hans" to GuideText("达莉亚·巴斯基亚", "zh-Hans"),
            ),
        )
        assertEquals("达莉亚·巴斯基亚", characterDisplayName(name, listOf("zh-Hans", "zh")))
        assertEquals("ダリア バスキア", characterDisplayName(name, listOf("ja")))
        assertEquals("Dalia Basquiat", characterDisplayName(name, listOf("en")))
        val noLatin = GuideLocalized(GuideText("八重垣 えりか", "ja"))
        assertEquals("八重垣 えりか", characterDisplayName(noLatin, listOf("en")))
    }

    @Test
    fun snapToSettlesOnTheTabWithoutATransition() = runTest {
        val motion = ShelfBookTabMotion(this, enhanced = true, initial = ShelfBookTab.About)
        motion.snapTo(ShelfBookTab.Guide)
        testScheduler.advanceUntilIdle()
        assertEquals(ShelfBookTab.Guide, motion.selected)
        assertEquals(ShelfBookTab.Guide, motion.shown)
        assertEquals(ShelfBookTab.Guide, motion.layers.single().tab)
        assertEquals(ShelfBookTab.Guide.ordinal.toFloat(), motion.indicator.value)
        assertEquals(1f, motion.progress.value)
    }

    @Test
    fun importedGuideMarkersKeepNumbersAndUnifyBullets() {
        assertEquals("1.", localGuideMarker("1."))
        assertEquals("①", localGuideMarker("①"))
        assertEquals("(3)", localGuideMarker("(3)"))
        assertEquals("→", localGuideMarker("⇒"))
        assertEquals("→", localGuideMarker("▶"))
        assertEquals("\u30FB", localGuideMarker("-"))
        assertEquals("\u30FB", localGuideMarker("＊"))
        assertEquals("\u30FB", localGuideMarker(""))
    }

    @Test
    fun importedGuideCharsetUsesFamiliarNames() {
        assertEquals("Shift_JIS", localGuideCharsetLabel("windows-31j"))
        assertEquals("UTF-16", localGuideCharsetLabel("UTF-16LE"))
        assertEquals("GB18030", localGuideCharsetLabel("GB18030"))
    }
}
