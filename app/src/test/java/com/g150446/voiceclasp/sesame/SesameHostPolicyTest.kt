package com.g150446.voiceclasp.sesame

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SesameHostPolicyTest {
    @Test fun onlyTailscaleRange() {
        assertTrue(SesameHostPolicy.isTailscaleAddress("100.64.0.1"))
        assertTrue(SesameHostPolicy.isTailscaleAddress("100.127.255.254"))
        assertFalse(SesameHostPolicy.isTailscaleAddress("100.63.255.255"))
        assertFalse(SesameHostPolicy.isTailscaleAddress("100.128.0.1"))
        assertFalse(SesameHostPolicy.isTailscaleAddress("192.168.1.10"))
        assertFalse(SesameHostPolicy.isTailscaleAddress("example.com"))
        assertFalse(SesameHostPolicy.isTailscaleAddress("100.64.0.01"))
    }
}
