package com.toeic.content.listening.core;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class YoutubeUrl {
    private static final Set<String> HOSTS = Set.of("www.youtube.com", "youtube.com", "m.youtube.com",
            "youtu.be", "www.youtube-nocookie.com");
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");

    private YoutubeUrl() {}

    public static boolean validId(String value) {
        return value != null && VIDEO_ID.matcher(value).matches();
    }

    public static String videoId(String url) {
        if (url == null || url.length() > 2048) {
            throw invalid();
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getPort() != -1) {
            throw invalid();
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (!HOSTS.contains(host) || !host.equalsIgnoreCase(uri.getRawAuthority())) {
            throw invalid();
        }
        String path = uri.getRawPath();
        String id = null;
        if (host.equals("youtu.be")) {
            id = path.substring(Math.min(1, path.length()));
        } else if (path.equals("/watch") && uri.getRawQuery() != null) {
            for (String part : uri.getRawQuery().split("&")) {
                if (part.equals("v") || part.startsWith("v=")) {
                    if (id != null || part.equals("v")) {
                        throw invalid();
                    }
                    id = part.substring(2);
                }
            }
        } else if (path.startsWith("/embed/")) {
            id = path.substring("/embed/".length());
        } else if (path.startsWith("/shorts/")) {
            id = path.substring("/shorts/".length());
        }
        if (!validId(id)) {
            throw invalid();
        }
        return id;
    }

    private static ListeningException invalid() {
        return new ListeningException(400, "INVALID_YOUTUBE_URL", "Invalid YouTube URL",
                Map.of("field", "youtubeUrl"));
    }
}
