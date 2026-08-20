package com.yiqiu.shirohaquiz.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {
    @Test
    fun comparesNumericVersionParts() {
        assertTrue(AppUpdateManager.isVersionNewer("v0.9.8.5-xuebing.1", "0.9.8.4"))
        assertTrue(AppUpdateManager.isVersionNewer("v1.0.0", "0.9.8.5-xuebing.1"))
        assertFalse(AppUpdateManager.isVersionNewer("v0.9.8.4", "0.9.8.4"))
        assertFalse(AppUpdateManager.isVersionNewer("v0.9.8.3", "0.9.8.4"))
    }
}
