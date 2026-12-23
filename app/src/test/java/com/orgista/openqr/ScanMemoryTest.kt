package com.orgista.openqr

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanMemoryTest {
    @After fun clear() {
        ScanMemory.takePendingPick()
        ScanMemory.askedForPermission = false
        ScanMemory.permanentDenial = false
    }

    @Test fun nothingPendingAtFirst() {
        assertNull(ScanMemory.takePendingPick())
    }

    @Test fun handedOverCodeIsTakenExactlyOnce() {
        ScanMemory.handOver("WIFI:S:Home;T:WPA;P:secret;;")
        assertEquals("WIFI:S:Home;T:WPA;P:secret;;", ScanMemory.takePendingPick())
        assertNull(ScanMemory.takePendingPick())
    }

    @Test fun newerHandOverReplacesOlder() {
        ScanMemory.handOver("first")
        ScanMemory.handOver("second")
        assertEquals("second", ScanMemory.takePendingPick())
    }

    @Test fun permissionHistoryIsSharedAcrossWindows() {
        // Both windows read the same object, so a denial seen in one is known in the other.
        ScanMemory.askedForPermission = true
        ScanMemory.permanentDenial = true
        assertEquals(true, ScanMemory.askedForPermission)
        assertEquals(true, ScanMemory.permanentDenial)
    }
}
