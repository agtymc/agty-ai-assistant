package org.agty.aiassistant.security;

import java.net.URI;

/** External browser navigation accepts absolute HTTP(S) URLs only. */
public final class BrowserUrls {
    private BrowserUrls() { }

    public static URI requireHttpUrl(String value) {
        if (value == null) throw new IllegalArgumentException("URL отсутствует.");
        URI uri = URI.create(value);
        String scheme = uri.getScheme();
        if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getUserInfo() != null)
            throw new IllegalArgumentException("Требуется абсолютный URL HTTP(S) без учётных данных.");
        return uri;
    }
}
