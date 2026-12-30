package dev.droidtop.library.integrations

import dev.droidtop.pluginhost.OpenTarget
import dev.droidtop.pluginhost.Outcome
import dev.droidtop.pluginhost.ReportItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetadataReviewProjectionTest {
    private fun pick(id: String) = ReportItem("A", Outcome.NEEDS_PICK, open = OpenTarget.Game(id))

    @Test fun repeatedScansDoNotReplaceThePersistentGameQueue() {
        val reports = List(4) { listOf(pick("game1"), pick("game2")) }
        assertTrue(reports.all { MetadataReviewProjection.reportNeedsAttention(it, false, true) })
        assertTrue(reports.none { MetadataReviewProjection.reportNeedsAttention(it, true, true) })
        assertEquals(listOf("game1", "game2"), MetadataReviewProjection.distinctGames(
            listOf(MetadataReviewGame("game2", "A"), MetadataReviewGame("game1", "A"), MetadataReviewGame("game2", "A")),
        ).map { it.id })
    }

    @Test fun realFailureAndUnknownTargetSurvive() {
        assertTrue(MetadataReviewProjection.reportNeedsAttention(listOf(pick("game1"), ReportItem("B", Outcome.FAILED)), true, true))
        assertTrue(MetadataReviewProjection.reportNeedsAttention(listOf(ReportItem("B", Outcome.NEEDS_PICK)), true, true))
        assertTrue(MetadataReviewProjection.reportNeedsAttention(listOf(pick("")), true, true))
        assertTrue(MetadataReviewProjection.reportNeedsAttention(listOf(ReportItem("B", Outcome.NEEDS_PICK, open = OpenTarget.Place("downloads"))), true, true))
    }

    @Test fun otherKindsAndUnfinishedScansRetainReview() {
        assertTrue(MetadataReviewProjection.reportNeedsAttention(listOf(pick("game1")), true, false))
        assertFalse(MetadataReviewProjection.reportNeedsAttention(listOf(ReportItem("B", Outcome.DONE)), true, true))
    }

    @Test fun anEmptyAuthoritativeQueueRemovesStaleAttentionWithoutChangingHistory() {
        val report = listOf(pick("gone"))
        assertFalse(MetadataReviewProjection.reportNeedsAttention(report, true, true))
        assertEquals(Outcome.NEEDS_PICK, report.single().outcome)
    }
}
