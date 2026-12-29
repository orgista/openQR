package com.orgista.openqr.payload

import android.app.Activity
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

class WifiSaveResultTest {
    @Test fun successAndAlreadyExists() {
        for (code in listOf(Settings.ADD_WIFI_RESULT_SUCCESS, Settings.ADD_WIFI_RESULT_ALREADY_EXISTS)) {
            assertEquals(WifiSaveResult.Saved, wifiSaveResult(Activity.RESULT_OK, listOf(code)))
        }
    }
    @Test fun cancellationIsQuietEvenWithResultData() {
        assertEquals(WifiSaveResult.Cancelled, wifiSaveResult(Activity.RESULT_CANCELED, listOf(Settings.ADD_WIFI_RESULT_SUCCESS)))
        assertEquals(WifiSaveResult.Cancelled, wifiSaveResult(Activity.RESULT_CANCELED, listOf(Settings.ADD_WIFI_RESULT_ADD_OR_UPDATE_FAILED)))
    }
    @Test fun emptyAndMissingResultsAreQuiet() {
        assertEquals(WifiSaveResult.Cancelled, wifiSaveResult(Activity.RESULT_OK, null))
        assertEquals(WifiSaveResult.Cancelled, wifiSaveResult(Activity.RESULT_OK, emptyList()))
    }
    @Test fun realFailureAndMalformedResultsFail() {
        assertEquals(WifiSaveResult.Failed, wifiSaveResult(Activity.RESULT_OK, listOf(Settings.ADD_WIFI_RESULT_ADD_OR_UPDATE_FAILED)))
        assertEquals(WifiSaveResult.Failed, wifiSaveResult(Activity.RESULT_OK, listOf(99)))
        assertEquals(WifiSaveResult.Failed, wifiSaveResult(Activity.RESULT_OK, listOf(0, 1)))
        assertEquals(WifiSaveResult.Failed, wifiSaveResult(42, listOf(0)))
    }
}
