package com.orgista.openqr.payload

import android.app.Activity
import android.provider.Settings

enum class WifiSaveResult { Saved, Cancelled, Failed }

/** Cancellation/missing results dismiss quietly; explicit failures never claim success. */
fun wifiSaveResult(resultCode: Int, results: List<Int>?): WifiSaveResult = when {
    resultCode == Activity.RESULT_CANCELED || results.isNullOrEmpty() -> WifiSaveResult.Cancelled
    resultCode == Activity.RESULT_OK && results.size == 1 &&
        results[0] in listOf(Settings.ADD_WIFI_RESULT_SUCCESS, Settings.ADD_WIFI_RESULT_ALREADY_EXISTS) -> WifiSaveResult.Saved
    else -> WifiSaveResult.Failed
}
