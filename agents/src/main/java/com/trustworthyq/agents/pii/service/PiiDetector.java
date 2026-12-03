package com.trustworthyq.agents.pii.service;

import com.trustworthyq.agents.pii.config.PiiProperties;
import com.trustworthyq.agents.pii.dto.PiiResult;
import com.trustworthyq.agents.pii.dto.PiiRule;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import static com.trustworthyq.agents.pii.dto.PiiResult.Status.*;

public final class PiiDetector {
    public static final char CELL_BOUNDARY = '\u001f';
    public static final char NUMERIC_CELL = '\u001e';
    private static final int CONTEXT = 48;
    private static final Set<String> EXTENSIONS = Set.of("txt", "md", "csv", "tsv", "json", "xml", "html",
            "htm", "yaml", "yml", "log", "rst", "tex");
    private static final Set<String> EXTRACTED_EXTENSIONS = Set.of("pdf", "docx", "xlsx", "pptx", "docm", "xlsm", "pptm");
    private final PiiProperties config;
    private final EnumSet<PiiRule> confirmed = EnumSet.noneOf(PiiRule.class);
    private final EnumSet<PiiRule> review = EnumSet.noneOf(PiiRule.class);
    private final Set<PiiRule> rules;
    private final boolean extractedFormat;
    private final boolean spreadsheet;
    private final StringBuilder window = new StringBuilder();
    private final java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();
    private final ByteBuffer trailing = ByteBuffer.allocate(4);
    private PiiResult.Status stopped;
    private long bytes;
    private int checked;
    private boolean firstCharacter = true;
    private boolean extractedTextProvided;

    public PiiDetector(PiiProperties config, String extension, String contentType) {
        this.config = config;
        this.rules = config.enabledDetectors().stream().map(PiiRule::valueOf).collect(Collectors.toSet());
        String normalizedExtension = extension.toLowerCase(Locale.ROOT);
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (!EXTRACTED_EXTENSIONS.contains(normalizedExtension)) {
            if (type.startsWith("application/pdf")) normalizedExtension = "pdf";
            else if (type.contains("spreadsheetml")) normalizedExtension = "xlsx";
            else if (type.contains("officedocument")) normalizedExtension = "docx";
        }
        this.extractedFormat = EXTRACTED_EXTENSIONS.contains(normalizedExtension);
        this.spreadsheet = normalizedExtension.equals("xlsx") || normalizedExtension.equals("xlsm");
        if (!config.enabled() || rules.isEmpty()) {
            stopped = NOT_SCANNED;
        } else if ((!EXTENSIONS.contains(normalizedExtension) && !extractedFormat && !type.startsWith("text/"))
                || !supportedContentType(type, normalizedExtension)) {
            stopped = UNSUPPORTED;
        }
    }

    private static boolean supportedContentType(String type, String extension) {
        if (EXTRACTED_EXTENSIONS.contains(extension)) {
            if (type.isEmpty() || type.startsWith("application/octet-stream") || type.startsWith("application/zip")) return true;
            return extension.equals("pdf") ? type.startsWith("application/pdf")
                    : type.contains("officedocument") || type.contains("ms-word")
                    || type.contains("ms-excel") || type.contains("ms-powerpoint");
        }
        String[] parts = type.split(";");
        String media = parts[0].strip();
        if (!(media.isEmpty() || media.startsWith("text/") || media.equals("application/json")
                || media.equals("application/xml") || media.equals("application/yaml") || media.equals("application/x-yaml") || media.equals("application/octet-stream"))) {
            return false;
        }
        for (String part : parts) {
            String parameter = part.strip().replace(" ", "").replace("\"", "");
            if (parameter.startsWith("charset=") && !parameter.equals("charset=utf-8")) {
                return false;
            }
        }
        return true;
    }

    public void feed(byte[] chunk, int length) {
        if (stopped != null || extractedFormat) {
            return;
        }
        int accepted = (int) Math.min(length, config.maxScanBytes() - bytes);
        bytes += accepted;
        try {
            decode(chunk, accepted, false);
            if (stopped == null && accepted < length) {
                stopped = PARTIAL;
            }
        } catch (RuntimeException error) {
            stopped = ERROR;
        }
    }

    /** Supplies text safely extracted from PDF/Office bytes already bounded by DocumentScanner. */
    public void scanExtractedText(String text, boolean complete) {
        if (!extractedFormat || stopped != null) return;
        extractedTextProvided = true;
        byte[] encoded = text.getBytes(StandardCharsets.UTF_8);
        int accepted = (int) Math.min(encoded.length, config.maxScanBytes());
        while (accepted > 0 && accepted < encoded.length && (encoded[accepted] & 0xc0) == 0x80) accepted--;
        String acceptedText = new String(encoded, 0, accepted, StandardCharsets.UTF_8);
        window.append(acceptedText);
        bytes = accepted;
        if (accepted < encoded.length || !complete || (!spreadsheet && acceptedText.isBlank())) stopped = PARTIAL;
        scan(true);
    }

    public PiiResult finish() {
        try {
            if (extractedFormat && !extractedTextProvided && stopped == null) stopped = UNSUPPORTED;
            if (stopped == null) {
                decode(new byte[0], 0, true);
            }
            if (stopped == PARTIAL) {
                scan(true);
            }
        } catch (RuntimeException error) {
            stopped = ERROR;
        }
        boolean complete = stopped == null;
        window.setLength(0);
        trailing.clear();
        EnumSet<PiiRule> found = EnumSet.copyOf(confirmed);
        found.addAll(review);
        var status = !confirmed.isEmpty() ? DETECTED
                : stopped == ERROR ? ERROR
                : !review.isEmpty() ? REVIEW_REQUIRED
                : complete ? NOT_DETECTED : stopped;
        review.removeAll(confirmed);
        return new PiiResult(status, names(found),
                found.stream().map(PiiRule::method).collect(Collectors.toUnmodifiableSet()), complete, "1.1",
                names(confirmed), names(review));
    }

    private static Set<String> names(Set<PiiRule> rules) {
        return rules.stream().map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }

    private void decode(byte[] chunk, int size, boolean end) {
        trailing.flip();
        ByteBuffer input = ByteBuffer.allocate(trailing.remaining() + size);
        input.put(trailing).put(chunk, 0, size).flip();
        trailing.clear();
        CharBuffer output = CharBuffer.allocate(input.remaining());
        var result = decoder.decode(input, output, end);
        if (result.isError()) {
            stopped = UNSUPPORTED;
            return;
        }
        trailing.put(input);
        output.flip();
        while (output.hasRemaining()) {
            char character = output.get();
            if (firstCharacter) {
                firstCharacter = false;
                if (character == '\uFEFF') {
                    continue;
                }
            }
            if (Character.isISOControl(character) && character != '\t'
                    && character != '\r' && character != '\n') {
                stopped = UNSUPPORTED;
                return;
            }
            window.append(character);
        }
        scan(end);
    }

    private void scan(boolean end) {
        // Hold enough text for the longest email, passport context, and the right boundary.
        int pending = Math.max(config.chunkOverlapChars(), 384);
        int limit = end ? window.length() : Math.max(checked, window.length() - pending);
        for (PiiRule rule : rules) {
            if (confirmed.contains(rule)) {
                continue;
            }
            var matcher = rule.pattern().matcher(window)
                    .region(checked, window.length()).useTransparentBounds(true);
            while (matcher.find() && matcher.start() < limit) {
                if (stopped == null || matcher.end() < window.length()) {
                    int start = Math.max(0, matcher.start() - CONTEXT);
                    for (int offset = matcher.start() - 1; offset >= start; offset--) {
                        if (window.charAt(offset) == CELL_BOUNDARY) {
                            start = offset + 1;
                            break;
                        }
                    }
                    boolean numericCell = start < matcher.start() && window.charAt(start) == NUMERIC_CELL;
                    var finding = rule.classify(matcher.group(), window.subSequence(start, matcher.start()));
                    if (numericCell && finding == PiiRule.Finding.CONFIRMED) finding = PiiRule.Finding.REVIEW;
                    if (finding == PiiRule.Finding.REVIEW) {
                        review.add(rule);
                    } else if (finding == PiiRule.Finding.CONFIRMED) {
                        confirmed.add(rule);
                        break;
                    }
                }
            }
        }
        int remove = Math.max(0, limit - CONTEXT);
        window.delete(0, remove);
        checked = limit - remove;
    }
}
