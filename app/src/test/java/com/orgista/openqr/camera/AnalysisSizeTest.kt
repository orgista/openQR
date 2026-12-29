package com.orgista.openqr.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnalysisSizeTest {
    @Test fun largestThirtyFpsOutputWinsRegardlessOfOrder() {
        val small = AnalysisSize(640, 480, 33_333_333)
        val large = AnalysisSize(1920, 1080, 33_333_333)
        val slow = AnalysisSize(3840, 2160, 66_666_666)
        assertEquals(large, chooseAnalysisSize(listOf(small, large, slow)))
        assertEquals(large, chooseAnalysisSize(listOf(slow, large, small)))
    }
    @Test fun aFastOutputBeyondTheBoundDoesNotWin() {
        val tested = AnalysisSize(1280, 960, 33_333_333)
        val huge = AnalysisSize(3840, 2160, 33_333_333)
        assertEquals(tested, chooseAnalysisSize(listOf(huge, tested)))
    }
    @Test fun unknownDurationsUseLargestBoundedOutput() {
        val small = AnalysisSize(640, 480, 0)
        val large = AnalysisSize(1280, 1280, 0)
        val huge = AnalysisSize(4000, 3000, 0)
        assertEquals(large, chooseAnalysisSize(listOf(small, huge, large)))
    }
    @Test fun noReasonableOutputUsesSmallestAndNoSizesReturnsNull() {
        val large = AnalysisSize(4000, 3000, 100_000_000)
        val small = AnalysisSize(2000, 2000, 100_000_000)
        assertEquals(small, chooseAnalysisSize(listOf(large, small)))
        assertNull(chooseAnalysisSize(emptyList()))
    }
}
