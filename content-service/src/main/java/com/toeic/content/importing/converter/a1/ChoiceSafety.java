package com.toeic.content.importing.converter.a1;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ChoiceSafety {
    enum Skip { CROSS_REFERENCE, ORDER_DEPENDENT, SEMANTICS_UNCERTAIN }

    private static final String CLAUSE_END = "\\h*+(?:\\z|[.,;:!?。．，；：！？])";
    // In a keyword reference, a lowercase 'a' before another word may be an article.
    private static final String LETTER_TOKEN = "(?:[A-Db-d]|a(?=" + CLAUSE_END + "))";
    private static final Pattern END_OF_CLAUSE = Pattern.compile(CLAUSE_END, Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern REFERENCES = Pattern.compile(
            "\\(([A-Da-d])\\)|\\[([A-Da-d])\\]"
            + "|(?i:\\b(?:option|choice|answer)s?\\s*+(?:(?:is|are|was)\\b\\s*+)?[:：=＝–—-]?\\s*+)"
            + "(" + LETTER_TOKEN + ")(?![\\p{L}\\p{N}_])"
            + "|(?:選項|选项|答案)\\s*+(?:[是為为]\\s*+)?[:：=＝]?\\s*+"
            + "(" + LETTER_TOKEN + ")(?![A-Za-z\\p{N}_])"
            + "|(?:^|(?<=[\\r\\n.!?;:。！？；：]))\\h*([A-D])\\.(?!\\p{N})", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern STANDALONE_LETTER = Pattern.compile(
            "(?<![\\p{L}\\p{N}_])" + LETTER_TOKEN + "(?![\\p{L}\\p{N}_])"
            // CJK conjunctions can delimit list entries without spaces.
            + "|(?<=[和與と])" + LETTER_TOKEN + "(?![A-Za-z\\p{N}_])");
    private static final Pattern ARTICLE = Pattern.compile(
            "A\\h+(?!(?:and|or|but|because|is|was|would)\\b)\\p{Ll}+");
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

    static boolean hasReference(String text) {
        return text != null && (REFERENCES.matcher(text).find() || hasUnverifiedLetter(text, new BitSet()));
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
        Matcher clauseEnd = END_OF_CLAUSE.matcher(text);
        while (matcher.find()) {
            int at = letterPosition(matcher);
            char letter = text.charAt(at);
            int oldIndex = Character.toUpperCase(letter) - 'A';
            int newIndex = order.indexOf(oldIndex);
            boolean lowercase = Character.isLowerCase(letter)
                    && (newIndex != 0 || matcher.group(1) != null || matcher.group(2) != null
                    || clauseEnd.region(at + 1, text.length()).lookingAt());
            rewritten.setCharAt(at, (char) ((lowercase ? 'a' : 'A') + newIndex));
            expected.add(oldOptions.get(oldIndex));
            expectedIndices.add(newIndex);
        }

        Matcher verification = REFERENCES.matcher(rewritten);
        BitSet verified = new BitSet();
        int index = 0;
        while (verification.find()) {
            int at = letterPosition(verification);
            int actual = Character.toUpperCase(rewritten.charAt(at)) - 'A';
            if (index >= expected.size() || actual != expectedIndices.get(index)
                    || !expected.get(index).equals(newOptions.get(actual))) {
                return null;
            }
            verified.set(at);
            index++;
        }
        if (index != expected.size() || hasUnverifiedLetter(rewritten, verified)) {
            return null;
        }
        return rewritten.toString();
    }

    private static boolean hasUnverifiedLetter(CharSequence text, BitSet verified) {
        Matcher letters = STANDALONE_LETTER.matcher(text);
        Matcher article = ARTICLE.matcher(text);
        while (letters.find()) {
            int at = letters.start();
            if (!verified.get(at) && !article.region(at, text.length()).lookingAt()) {
                return true;
            }
        }
        return false;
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
