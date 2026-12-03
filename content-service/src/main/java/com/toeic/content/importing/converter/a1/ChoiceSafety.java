package com.toeic.content.importing.converter.a1;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ChoiceSafety {
    enum Skip { CROSS_REFERENCE, ORDER_DEPENDENT, SEMANTICS_UNCERTAIN }

    private static final Pattern REFERENCES = Pattern.compile(
            "\\(([A-D])\\)|\\[([A-D])\\]|(?:(?i:\\b(?:option|choice|answer))|選項|答案)\\s*([A-D])(?![\\p{L}\\p{N}_])"
            + "|(?:^|(?<=[\\r\\n.!?;:。！？；：]))\\h*([A-D])\\.(?!\\p{N})", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern CROSS = Pattern.compile(
            "\\b(?:above|below)\\b|\\b[A-D](?:\\s+and\\s+|\\s*,\\s*)[A-D]\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ORDINAL_WORD = Pattern.compile(
            "\\b(?:first|second|third|fourth|former|latter)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d+(?:\\.\\d+)?");
    private static final Pattern ORDINAL = Pattern.compile("(\\d+)(?:st|nd|rd|th)", Pattern.CASE_INSENSITIVE);
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of("uuuu-M-d", "uuuu/M/d",
            "M/d/uuuu", "d/M/uuuu", "MMM d, uuuu", "MMMM d, uuuu", "d MMM uuuu", "d MMMM uuuu")
            .stream().map(pattern -> new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern)
                    .toFormatter(Locale.ENGLISH).withResolverStyle(ResolverStyle.STRICT)).toList();
    private static final Pattern UNCERTAIN = Pattern.compile(
            "\\b(?:other|previous|next|following|preceding|remaining)\\s+(?:option|choice|answer)s?\\b"
            + "|\\b[A-D]\\s*(?:/|&|or)\\s*[A-D]\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PARTIAL_LIST = Pattern.compile(
            "(?i:\\h*(?:,|/|&|\\band\\b|\\bor\\b)\\h*)([A-D])(?=\\h*(?:$|[.,;:!?。！？；：/&]))");

    private ChoiceSafety() {}

    static boolean hasReference(String text) {
        return text != null && REFERENCES.matcher(text).find();
    }

    static Skip skip(List<String> options) {
        List<String> normalized = options.stream().map(A1ReadingConverter::norm).toList();
        if (normalized.stream().anyMatch(option -> CROSS.matcher(option).find())) {
            return Skip.CROSS_REFERENCE;
        }
        if (normalized.stream().anyMatch(option -> ORDINAL_WORD.matcher(option).find())
                || monotone(normalized.stream().map(ChoiceSafety::orderValue).toList())
                || monotoneDates(normalized)) {
            return Skip.ORDER_DEPENDENT;
        }
        if (normalized.stream().distinct().count() != options.size()
                || options.stream().anyMatch(option -> hasReference(option) || UNCERTAIN.matcher(option).find())) {
            return Skip.SEMANTICS_UNCERTAIN;
        }
        return null;
    }

    private static <T extends Comparable<? super T>> boolean monotone(List<T> values) {
        if (values.contains(null)) {
            return false;
        }
        int direction = Integer.signum(values.get(1).compareTo(values.get(0)));
        for (int i = 2; i < values.size(); i++) {
            if (Integer.signum(values.get(i).compareTo(values.get(i - 1))) != direction) {
                return false;
            }
        }
        return direction != 0;
    }

    private static BigDecimal orderValue(String option) {
        if (NUMBER.matcher(option).matches()) {
            return new BigDecimal(option);
        }
        Matcher ordinal = ORDINAL.matcher(option);
        if (ordinal.matches()) {
            return new BigDecimal(ordinal.group(1));
        }
        return null;
    }

    private static boolean monotoneDates(List<String> options) {
        if (options.stream().anyMatch(option -> option.chars().noneMatch(Character::isDigit))) {
            return false;
        }
        for (DateTimeFormatter format : DATE_FORMATS) {
            try {
                if (monotone(options.stream().map(option -> LocalDate.parse(option, format)).toList())) {
                    return true;
                }
            } catch (DateTimeException invalid) {
                // A single consistent date format must parse the whole set.
            }
        }
        return false;
    }

    /** A null result means the rewritten references could not be verified. */
    static String rewrite(String text, List<Integer> order, List<String> oldOptions, List<String> newOptions) {
        Matcher matcher = REFERENCES.matcher(text);
        StringBuilder rewritten = new StringBuilder(text);
        List<String> expected = new ArrayList<>();
        List<Integer> expectedIndices = new ArrayList<>();
        Matcher partialList = PARTIAL_LIST.matcher(text);
        while (matcher.find()) {
            // A bare letter joined to a recognized reference may refer to a choice too.
            if (!oldOptions.equals(newOptions)
                    && partialList.region(matcher.end(), text.length()).lookingAt()) {
                return null;
            }
            int at = letterPosition(matcher);
            int oldIndex = text.charAt(at) - 'A';
            int newIndex = order.indexOf(oldIndex);
            rewritten.setCharAt(at, (char) ('A' + newIndex));
            expected.add(oldOptions.get(oldIndex));
            expectedIndices.add(newIndex);
        }

        Matcher verification = REFERENCES.matcher(rewritten);
        int index = 0;
        while (verification.find()) {
            int actual = rewritten.charAt(letterPosition(verification)) - 'A';
            if (index >= expected.size() || actual != expectedIndices.get(index)
                    || !expected.get(index).equals(newOptions.get(actual))) {
                return null;
            }
            index++;
        }
        return index == expected.size() ? rewritten.toString() : null;
    }

    private static int letterPosition(Matcher matcher) {
        for (int group = 1; group <= matcher.groupCount(); group++) {
            if (matcher.start(group) >= 0) {
                return matcher.start(group);
            }
        }
        throw new IllegalStateException("Missing reference capture");
    }
}
