package com.toeic.content.listening.entrypoints;

import java.math.BigInteger;
import java.util.regex.Pattern;

public record MediaRange(long start, long end, int status) {
    private static final Pattern SINGLE = Pattern.compile("([0-9]*)-([0-9]*)");

    public long length() {
        return end - start + 1;
    }

    public static MediaRange parse(String range, String ifRange, String etag, long size) {
        MediaRange full = new MediaRange(0, size - 1, 200);
        if (range == null || (ifRange != null && !ifRange.equals(etag)) || !range.startsWith("bytes=")) {
            return full;
        }
        String value = range.substring(6).strip();
        MediaRange unsatisfied = new MediaRange(0, 0, 416);
        if (value.indexOf(',') >= 0) {
            return unsatisfied;
        }
        var match = SINGLE.matcher(value);
        if (!match.matches() || (match.group(1).isEmpty() && match.group(2).isEmpty())) {
            return full;
        }

        BigInteger total = BigInteger.valueOf(size);
        String first = match.group(1);
        String last = match.group(2);
        if (first.isEmpty()) {
            BigInteger suffix = new BigInteger(last);
            if (suffix.signum() == 0) {
                return unsatisfied;
            }
            return new MediaRange(size - suffix.min(total).longValueExact(), size - 1, 206);
        }
        BigInteger start = new BigInteger(first);
        if (start.compareTo(total) >= 0) {
            return unsatisfied;
        }
        BigInteger end = last.isEmpty() ? total.subtract(BigInteger.ONE) : new BigInteger(last);
        if (end.compareTo(start) < 0) {
            return full;
        }
        return new MediaRange(start.longValueExact(), end.min(total.subtract(BigInteger.ONE)).longValueExact(), 206);
    }
}
