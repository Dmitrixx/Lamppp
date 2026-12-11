package dev.haku.lampac;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeHttpRequestPolicyTest {
    @Test
    public void missingOrNullPostDataUsesGet() {
        assertFalse(NativeHttpRequestPolicy.hasBody(null));
        assertEquals("GET", NativeHttpRequestPolicy.defaultMethod(false));
    }

    @Test
    public void booleanFalseIsLampaNoBodySentinel() {
        assertFalse(NativeHttpRequestPolicy.hasBody(Boolean.FALSE));
        assertEquals("GET", NativeHttpRequestPolicy.defaultMethod(
                NativeHttpRequestPolicy.hasBody(Boolean.FALSE)));
    }

    @Test
    public void realPayloadsStillUsePost() {
        assertTrue(NativeHttpRequestPolicy.hasBody("payload"));
        assertTrue(NativeHttpRequestPolicy.hasBody(""));
        assertTrue(NativeHttpRequestPolicy.hasBody(Boolean.TRUE));
        assertTrue(NativeHttpRequestPolicy.hasBody(new Object()));
        assertEquals("POST", NativeHttpRequestPolicy.defaultMethod(true));
    }

    @Test
    public void stringFalseIsNotTheBooleanSentinel() {
        assertTrue(NativeHttpRequestPolicy.hasBody("false"));
        assertEquals("POST", NativeHttpRequestPolicy.defaultMethod(
                NativeHttpRequestPolicy.hasBody("false")));
    }
}
