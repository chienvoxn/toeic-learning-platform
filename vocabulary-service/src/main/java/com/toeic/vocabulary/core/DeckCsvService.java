package com.toeic.vocabulary.core;

import com.toeic.vocabulary.core.DeckAccessPolicy.Action;
import com.toeic.vocabulary.core.DeckAccessPolicy.Actor;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeckCsvService {
    public static final int MAX_CSV_BYTES = 1_048_576; // 1 MiB
    public static final int MAX_CSV_ROWS = 1_000;
    private static final int MAX_RECORD_CHARS = 16_384;
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cc}<>]");
    private static final List<String> REQUIRED_COLUMNS = List.of(
            "english_word", "ipa", "part_of_speech", "vietnamese_meaning",
            "example_sentence_en", "example_sentence_vi"
    );

    public record CsvExportResult(String filename, byte[] content) {}
    public record CsvRowError(int line, String field, String code) {}
    public record CsvImportResult(int created, int skipped, List<CsvRowError> errors) {}

    private final DeckStore decks;
    private final FlashcardStore cards;
    private final AdvisoryLockManager locks;
    private final Clock clock;
    private final DeckAccessPolicy access = new DeckAccessPolicy();

    public DeckCsvService(DeckStore decks, FlashcardStore cards, AdvisoryLockManager locks, Clock clock) {
        this.decks = decks;
        this.cards = cards;
        this.locks = locks;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CsvExportResult exportCsv(Actor actor, UUID deckId) {
        Deck deck = decks.findById(deckId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
        access.check(new DeckAccessPolicy.Access(actor, clock.instant(), false), deck, Action.EXPORT);

        List<Flashcard> liveCards = cards.findByDeckIdOrderByPosition(deckId);
        String sourceLicense = deck.getCopiedFromDeckId() != null ? deck.getSourceLicense() : deck.getLicense();
        String sourceAttribution = deck.getCopiedFromDeckId() != null
                ? deck.getSourceAttribution()
                : deck.getAuthorAttribution();
        String sourceDeckId = deck.getCopiedFromDeckId() != null
                ? deck.getCopiedFromDeckId().toString()
                : deck.getDeckId().toString();

        StringBuilder sb = new StringBuilder();
        sb.append("english_word,ipa,part_of_speech,vietnamese_meaning,example_sentence_en,example_sentence_vi,toeic_tip,position,source_license,source_attribution,source_deck_id\r\n");
        for (Flashcard card : liveCards) {
            sb.append(csvCell(card.getEnglishWord())).append(',')
              .append(csvCell(card.getIpa())).append(',')
              .append(csvCell(card.getPartOfSpeech())).append(',')
              .append(csvCell(card.getVietnameseMeaning())).append(',')
              .append(csvCell(card.getExampleSentenceEn())).append(',')
              .append(csvCell(card.getExampleSentenceVi())).append(',')
              .append(csvCell(card.getToeicTip())).append(',')
              .append(card.getPosition()).append(',')
              .append(csvCell(sourceLicense)).append(',')
              .append(csvCell(sourceAttribution)).append(',')
              .append(csvCell(sourceDeckId)).append("\r\n");
        }

        String safeSlug = deck.getSlug() == null ? "deck" : deck.getSlug().replaceAll("[^a-zA-Z0-9._-]", "_");
        if (safeSlug.isBlank()) safeSlug = "deck";
        return new CsvExportResult(safeSlug + ".csv", sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CsvImportResult importCsv(Actor actor, UUID deckId, String mode, Long expectedVersion, byte[] fileBytes) {
        if (mode != null && !"APPEND".equalsIgnoreCase(mode)) {
            throw new DeckOperationException(400, "VALIDATION_ERROR", "Only mode=APPEND is supported");
        }
        if (fileBytes == null || fileBytes.length == 0) {
            throw new DeckOperationException(400, "CSV_INVALID", "CSV file is empty",
                    List.of(new CsvRowError(1, "file", "EMPTY_FILE")));
        }
        if (fileBytes.length > MAX_CSV_BYTES) {
            throw new DeckOperationException(413, "CSV_TOO_LARGE", "CSV file exceeds 1 MiB limit",
                    Map.of("limit", MAX_CSV_BYTES, "current", fileBytes.length));
        }

        Instant now = clock.instant();
        Deck deck = decks.lockForUpdate(deckId)
                .orElseThrow(() -> new DeckNotFoundException("Deck not found: " + deckId));
        access.check(new DeckAccessPolicy.Access(actor, now, false), deck, Action.IMPORT);
        if (expectedVersion != null && expectedVersion != deck.getVersion()) {
            throw new StaleVersionException("Deck version has changed");
        }
        if (deck.getStatus() != DeckStatus.ACTIVE || deck.getVisibility() != DeckVisibility.PRIVATE) {
            throw new DeckOperationException(409, "INVALID_STATE_TRANSITION",
                    "CSV import is only allowed into ACTIVE PRIVATE decks");
        }

        String text = decodeUtf8(fileBytes);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        text = text.replace("\r\n", "\n").replace("\r", "\n");

        List<List<String>> rows = parseCsv(text);
        if (rows.isEmpty()) {
            throw new DeckOperationException(400, "CSV_INVALID", "CSV header is missing",
                    List.of(new CsvRowError(1, "file", "EMPTY_FILE")));
        }

        List<String> header = rows.get(0);
        Map<String, Integer> colIndex = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            colIndex.put(header.get(i).trim(), i);
        }
        List<CsvRowError> headerErrors = new ArrayList<>();
        for (String req : REQUIRED_COLUMNS) {
            if (!colIndex.containsKey(req)) {
                headerErrors.add(new CsvRowError(1, req, "MISSING_COLUMN"));
            }
        }
        if (!headerErrors.isEmpty()) {
            throw new DeckOperationException(400, "CSV_INVALID", "Missing required CSV columns", headerErrors);
        }

        int dataRowCount = rows.size() - 1;
        if (dataRowCount > MAX_CSV_ROWS) {
            throw new DeckOperationException(413, "CSV_TOO_LARGE", "CSV exceeds 1,000 data rows limit",
                    Map.of("limit", MAX_CSV_ROWS, "current", dataRowCount));
        }

        List<CsvRowError> errors = new ArrayList<>();
        List<ParsedCard> parsed = new ArrayList<>();
        for (int r = 1; r < rows.size(); r++) {
            int line = r + 1;
            List<String> row = rows.get(r);
            String englishWord = validateField(row, colIndex.get("english_word"), line, "english_word", 120, true, errors);
            String ipa = validateField(row, colIndex.get("ipa"), line, "ipa", 120, true, errors);
            String partOfSpeech = validateField(row, colIndex.get("part_of_speech"), line, "part_of_speech", 32, true, errors);
            String vietnameseMeaning = validateField(row, colIndex.get("vietnamese_meaning"), line, "vietnamese_meaning", 300, true, errors);
            String exampleEn = validateField(row, colIndex.get("example_sentence_en"), line, "example_sentence_en", 500, true, errors);
            String exampleVi = validateField(row, colIndex.get("example_sentence_vi"), line, "example_sentence_vi", 500, true, errors);
            String toeicTip = colIndex.containsKey("toeic_tip")
                    ? validateField(row, colIndex.get("toeic_tip"), line, "toeic_tip", 400, false, errors)
                    : null;
            if (errors.isEmpty()) {
                parsed.add(new ParsedCard(englishWord, ipa, partOfSpeech, vietnameseMeaning, exampleEn, exampleVi, toeicTip));
            }
        }

        if (!errors.isEmpty()) {
            throw new DeckOperationException(400, "CSV_INVALID", "CSV validation failed", errors);
        }

        if (deck.getOwnerId() != null) {
            locks.acquireTransactionAdvisoryLock("card-owner:" + deck.getOwnerId());
        }
        int currentDeckCards = cards.countByDeckId(deckId);
        if (currentDeckCards + parsed.size() > 1000) {
            throw new DeckOperationException(409, "QUOTA_EXCEEDED", "Deck card quota exceeded",
                    Map.of("limit", 1000, "current", currentDeckCards));
        }
        if (deck.getOwnerId() != null) {
            int totalOwned = cards.countActiveByOwnerId(deck.getOwnerId());
            if (totalOwned + parsed.size() > 10000) {
                throw new DeckOperationException(409, "QUOTA_EXCEEDED", "Total card quota exceeded",
                        Map.of("limit", 10000, "current", totalOwned));
            }
        }

        int nextPos = cards.maxActivePosition(deckId) + 1;
        for (ParsedCard pc : parsed) {
            cards.save(Flashcard.create(deckId, nextPos++, pc.englishWord, pc.ipa, pc.partOfSpeech,
                    pc.vietnameseMeaning, pc.exampleEn, pc.exampleVi, pc.toeicTip, now));
        }
        deck.touchContent(now);
        return new CsvImportResult(parsed.size(), 0, List.of());
    }

    private record ParsedCard(String englishWord, String ipa, String partOfSpeech, String vietnameseMeaning,
                              String exampleEn, String exampleVi, String toeicTip) {}

    private static String csvCell(String value) {
        if (value == null) return "";
        String safe = value;
        if (!safe.isEmpty()) {
            char first = safe.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                safe = "'" + safe;
            }
        }
        boolean needsQuotes = safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0
                || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0;
        if (!needsQuotes) return safe;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    private static String decodeUtf8(byte[] bytes) {
        try {
            CharBuffer cb = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            return cb.toString();
        } catch (CharacterCodingException ex) {
            throw new DeckOperationException(400, "CSV_INVALID", "File is not valid UTF-8",
                    List.of(new CsvRowError(1, "file", "INVALID_UTF8")));
        }
    }

    private static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        int recordChars = 0;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            recordChars++;
            if (recordChars > MAX_RECORD_CHARS) {
                throw new DeckOperationException(413, "CSV_TOO_LARGE", "CSV row exceeds maximum allowed length");
            }
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else {
                if (c == '"' && cell.isEmpty()) {
                    inQuotes = true;
                } else if (c == ',') {
                    currentRow.add(cell.toString());
                    cell.setLength(0);
                } else if (c == '\n') {
                    currentRow.add(cell.toString());
                    cell.setLength(0);
                    if (!(currentRow.size() == 1 && currentRow.get(0).isEmpty())) {
                        rows.add(currentRow);
                    }
                    currentRow = new ArrayList<>();
                    recordChars = 0;
                } else {
                    cell.append(c);
                }
            }
        }
        if (inQuotes) {
            throw new DeckOperationException(400, "CSV_INVALID", "Unclosed quoted field in CSV",
                    List.of(new CsvRowError(rows.size() + 1, "file", "MALFORMED_CSV")));
        }
        if (!cell.isEmpty() || !currentRow.isEmpty()) {
            currentRow.add(cell.toString());
            if (!(currentRow.size() == 1 && currentRow.get(0).isEmpty())) {
                rows.add(currentRow);
            }
        }
        return rows;
    }

    private static String validateField(List<String> row, Integer idx, int line, String field,
                                        int maxLen, boolean required, List<CsvRowError> errors) {
        String raw = (idx != null && idx < row.size()) ? row.get(idx) : null;
        if (raw == null || raw.isBlank()) {
            if (required) errors.add(new CsvRowError(line, field, "REQUIRED"));
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() >= 2 && trimmed.charAt(0) == '\'') {
            char next = trimmed.charAt(1);
            if (next == '=' || next == '+' || next == '-' || next == '@' || next == '\t' || next == '\r') {
                trimmed = trimmed.substring(1);
            }
        }
        if (CONTROL_CHARS.matcher(trimmed).find()) {
            errors.add(new CsvRowError(line, field, "CONTROL_CHAR"));
            return null;
        }
        if (trimmed.codePointCount(0, trimmed.length()) > maxLen) {
            errors.add(new CsvRowError(line, field, "TOO_LONG"));
            return null;
        }
        return trimmed;
    }
}
