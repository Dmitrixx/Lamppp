package dev.haku.lampac;

/**
 * Request-body rules for the pinned Lampa AndroidJS bridge contract.
 *
 * Lampa passes Boolean false as the sentinel for a GET request with no body.
 * A string containing "false" is an ordinary payload and must not be discarded.
 */
final class NativeHttpRequestPolicy {
    private NativeHttpRequestPolicy() { }

    static boolean hasBody(Object postData) {
        return postData != null && !Boolean.FALSE.equals(postData);
    }

    static String defaultMethod(boolean hasBody) {
        return hasBody ? "POST" : "GET";
    }
}
