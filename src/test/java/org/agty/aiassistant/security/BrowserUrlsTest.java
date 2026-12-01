package org.agty.aiassistant.security;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BrowserUrlsTest {
    @Test void rejectsMissingSchemesMalformedUrlsAndNonWebDestinationsWithoutNullPointerException() {
        for (String value : new String[]{null, "", "relative/path", "//example.com", "https:/missing-host", "http://bad host",
                "javascript:alert(1)", "file:///etc/passwd", "https://user:password@example.com"})
            assertThrows(IllegalArgumentException.class, () -> BrowserUrls.requireHttpUrl(value), String.valueOf(value));
    }

    @Test void acceptsAbsoluteWebUrlsIncludingLocalOAuthCallbacks() {
        for (String value : new String[]{"https://example.com/oauth?code=placeholder", "HTTP://localhost:1455/auth/callback"})
            assertEquals(value, BrowserUrls.requireHttpUrl(value).toString());
    }
}
