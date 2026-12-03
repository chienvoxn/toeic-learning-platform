package com.toeic.content.importing.converter.a1;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ChoiceSafety {
    enum Skip {
        CROSS_REFERENCE, ORDER_DEPENDENT, SEMANTICS_UNCERTAIN, LETTER_REFERENCE;

        String reason() {
            return this == LETTER_REFERENCE ? "letter-reference" : name();
        }
    }

    private static final Pattern STANDALONE_LETTER = Pattern.compile(
            "(?<![A-Za-z0-9_])(?:[A-Db-d]|a(?=\\h*+(?:\\z|[.,;:!\\u3002\\uFF0C\\uFF1B\\uFF1A\\uFF01\\uFF1F\\u3001])))(?![A-Za-z0-9_])"
            + "|(?<=\\()a(?=\\))|(?<=\\[)a(?=\\])");
    private static final Pattern ARTICLE = Pattern.compile(
            "[Aa]\\h+(?!(?:and|or|but|because|is|was|would)\\b)\\p{Ll}+");
    private static final Pattern KEYWORD_BEFORE_LETTER = Pattern.compile(
            "(?:\\b(?:option|choice|answer)s?(?:\\s+(?:is|was|are|were))?|(?:[\\u9078\\u9009][\\u9805\\u9879]|\\u7B54\\u6848)(?:[\\u662F\\u70BA\\u4E3A])?)\\s*[:\\uFF1A=\\-\\u2013\\u2014]?\\s*\\z",
            Pattern.CASE_INSENSITIVE);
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

    private ChoiceSafety() {}

    private static boolean hasReference(String text) {
        if (text == null) {
            return false;
        }
        Matcher letters = STANDALONE_LETTER.matcher(text);
        Matcher article = ARTICLE.matcher(text);
        Matcher keywordPrefix = KEYWORD_BEFORE_LETTER.matcher(text);
        while (letters.find()) {
            if (keywordPrefix.region(0, letters.start()).find()
                    || !article.region(letters.start(), text.length()).lookingAt()) {
                return true;
            }
        }
        return false;
    }

    static Skip skip(List<String> options, String prompt, String passage, String explanation) {
        if (hasReference(prompt) || hasReference(passage) || hasReference(explanation)) {
            return Skip.LETTER_REFERENCE;
        }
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
}
