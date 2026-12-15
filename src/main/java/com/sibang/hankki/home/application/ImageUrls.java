package com.sibang.hankki.home.application;

import java.net.URI;
import java.util.Locale;

/** Which image URLs an admin may save: an absolute http(s) URL or a path under /images/. */
public final class ImageUrls {

    private ImageUrls() {
    }

    public static boolean isValid(String value) {
        if (value.contains("\\") || value.startsWith("//")) {
            return false;
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            return false;
        }
        if (value.startsWith("/images/")) {
            return !uri.isAbsolute() && uri.getRawAuthority() == null && !unsafePath(uri.getRawPath());
        }
        String scheme = uri.getScheme();
        return scheme != null
                && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                && uri.getHost() != null;
    }

    static boolean unsafePath(String path) {
        if (path == null) {
            return true;
        }
        String normalized = path.toLowerCase(Locale.ROOT);
        return normalized.contains("//") || normalized.contains("/../") || normalized.endsWith("/..")
                || normalized.contains("%2e") || normalized.contains("%5c");
    }
}
