package com.orgista.openqr

/** The same scanner in its own small window; the manifest gives it the pill size. */
class CompactActivity : MainActivity() {
    override val compactWindow = true
}
