package org.enfilade.mobile.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(UpdateChecker.isNewerVersion("0.1.0", "v0.1.1"))
        assertTrue(UpdateChecker.isNewerVersion("0.1.0", "0.2.0"))
        assertTrue(UpdateChecker.isNewerVersion("0.9.9", "1.0.0"))
        assertFalse(UpdateChecker.isNewerVersion("0.1.0", "v0.1.0"))
        assertFalse(UpdateChecker.isNewerVersion("0.2.0", "v0.1.9"))
        assertFalse(UpdateChecker.isNewerVersion("0.1.0", "0.1.0-rc1"))
    }
}
