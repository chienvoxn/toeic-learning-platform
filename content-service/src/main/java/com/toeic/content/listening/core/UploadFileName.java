package com.toeic.content.listening.core;

import java.util.Locale;

public final class UploadFileName {
    private UploadFileName() {}

    public static String clean(String input) {
        String basename = input.substring(Math.max(input.lastIndexOf('/'), input.lastIndexOf((char) 92)) + 1).strip();
        if (!basename.toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            throw new ListeningException(415, "UNSUPPORTED_MEDIA_TYPE", "Only MP4 videos are supported");
        }
        StringBuilder name = new StringBuilder();
        basename.substring(0, basename.length() - 4).codePoints()
                .filter(cp -> !Character.isISOControl(cp) && Character.getType(cp) != Character.FORMAT
                        && Character.getType(cp) != Character.SURROGATE)
                .map(cp -> "<>:\"|?*".indexOf(cp) >= 0 ? '_' : cp)
                .limit(251)
                .forEach(name::appendCodePoint);
        String stem = name.toString().strip();
        return (stem.isBlank() ? "video" : stem) + ".mp4";
    }
}
