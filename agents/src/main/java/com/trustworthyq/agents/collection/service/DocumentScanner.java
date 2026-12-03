package com.trustworthyq.agents.collection.service;

import com.trustworthyq.agents.collection.dto.DocumentEvidence;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;

public final class DocumentScanner {
    private static final int MAX_TEXT_BYTES = 1024 * 1024;
    private static final int MAX_UNTYPED_TEXT_BYTES = 64 * 1024;
    private static final int MAX_DOCUMENT_BYTES = 8 * 1024 * 1024;
    private static final int MAX_REFERENCES = 2000;
    private static final int MAX_FINGERPRINTS = 128;
    private static final Pattern WORDS = Pattern.compile("[\\p{L}\\p{N}]{2,64}");
    private static final Pattern IDENTIFIERS = Pattern.compile(
            "(?U)\\b(договор|проект|заказ|contract|project|order|invoice)\\s*(?:№|#|:|no\\.?\\s*)\\s*"
                    + "([\\p{L}\\p{N}][\\p{L}\\p{N}._/-]{2,47})(?![\\p{L}\\p{N}])");
    private static final Set<String> TEXT_EXTENSIONS = Set.of("txt", "md", "csv", "tsv", "json", "xml", "html",
            "htm", "yaml", "yml", "log", "rst", "tex");
    private static final Pattern REFERENCES = Pattern.compile(
            "(?i)(?:\\]\\(<?([^<>\\r\\n)]{1,2048})>?\\)|(?:href|src)\\s*=\\s*[\"']([^\"'\\r\\n]{1,2048})[\"']"
                    + "|(?<![\\p{L}\\p{N}_.@/:-])((?:s3://|file:///)?[\\p{L}\\p{N}_.%~+/\\\\-]{1,2048}"
                    + "\\.(?:txt|md|csv|tsv|json|xml|html?|ya?ml|pdf|docx?|xlsx?|pptx?|odt|ods|zip))"
                    + "(?![\\p{L}\\p{N}_@/]))");

    private enum Format { TEXT, PDF, OFFICE, UNSUPPORTED }

    private final Format format;
    private final boolean probeUntypedText;
    private final Path filesystemRoot;
    private final Map<UUID, String> terms;
    private final boolean spreadsheet;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private boolean truncated;
    private DocumentText parsedDocument;

    public DocumentScanner(String extension, String contentType, Map<UUID, String> terms) {
        this(extension, contentType, terms, null);
    }

    DocumentScanner(String extension, String contentType, Map<UUID, String> terms, Path filesystemRoot) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        spreadsheet = Set.of("xlsx", "xlsm").contains(extension.toLowerCase(Locale.ROOT))
                || type.contains("spreadsheetml") || type.contains("ms-excel.sheet");
        String mediaType = type.split(";", 2)[0].strip();
        this.probeUntypedText = mediaType.isEmpty() || mediaType.equals("application/octet-stream")
                || mediaType.equals("binary/octet-stream");
        this.format = switch (extension.toLowerCase(Locale.ROOT)) {
            case "pdf" -> Format.PDF;
            case "docx", "xlsx", "pptx", "docm", "xlsm", "pptm" -> Format.OFFICE;
            default -> type.startsWith("application/pdf") ? Format.PDF
                    : type.contains("officedocument") ? Format.OFFICE
                    : TEXT_EXTENSIONS.contains(extension.toLowerCase(Locale.ROOT)) || type.startsWith("text/")
                    ? Format.TEXT : Format.UNSUPPORTED;
        };
        this.terms = terms;
        this.filesystemRoot = filesystemRoot;
    }

    void feed(byte[] buffer, int length) {
        if (format == Format.UNSUPPORTED && !probeUntypedText) return;
        int limit = switch (format) {
            case TEXT -> MAX_TEXT_BYTES;
            case PDF, OFFICE -> MAX_DOCUMENT_BYTES;
            case UNSUPPORTED -> MAX_UNTYPED_TEXT_BYTES;
        };
        int count = Math.min(length, limit - bytes.size());
        bytes.write(buffer, 0, count);
        truncated |= count < length;
    }

    public DocumentEvidence finish(String eTag) {
        boolean untyped = format == Format.UNSUPPORTED;
        var document = switch (format) {
            case PDF -> truncated ? new DocumentText("", Set.of(), false) : DocumentText.pdf(bytes.toByteArray());
            case OFFICE -> truncated ? new DocumentText("", Set.of(), false) : DocumentText.office(bytes.toByteArray(), spreadsheet);
            case TEXT -> plainText();
            case UNSUPPORTED -> truncated || bytes.size() == 0
                    ? new DocumentText("", Set.of(), false) : plainText();
        };
        if (untyped && !document.complete()) {
            return new DocumentEvidence(Set.of(), Set.of(), Set.of(), false, false, eTag, Set.of(), Set.of(), false);
        }
        boolean contentRulesComplete = !truncated && document.complete();
        parsedDocument = document;
        String content = document.content();
        String folded = content.toLowerCase(Locale.ROOT);
        Set<UUID> matches = new LinkedHashSet<>();
        terms.forEach((id, term) -> {
            if (!term.isBlank() && folded.contains(term.toLowerCase(Locale.ROOT))) matches.add(id);
        });
        Set<String> references = new LinkedHashSet<>();
        Set<String> explicitLinks = new LinkedHashSet<>();
        document.links().forEach(value -> addReference(references, explicitLinks, value, true));
        var matcher = REFERENCES.matcher(content);
        while (matcher.find()) {
            String value = matcher.group(1) != null ? matcher.group(1)
                    : matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
            addReference(references, explicitLinks, value, matcher.group(1) != null || matcher.group(2) != null);
            if (references.size() >= MAX_REFERENCES) {
                truncated = true;
                break;
            }
        }
        // For an untyped stream, a decoded term or explicit link is useful evidence.
        // Decoding alone does not establish complete dependency coverage.
        return new DocumentEvidence(references, terms.keySet(), matches, !untyped && !truncated && document.complete(),
                !untyped, eTag, untyped ? Set.of() : fingerprints(folded), explicitLinks, contentRulesComplete,
                contentRulesComplete && document.piiComplete() ? RetentionEvents.extract(document.piiContent()) : Map.of());
    }

    public boolean usesExtractedText() {
        return format == Format.PDF || format == Format.OFFICE;
    }

    public String extractedText() {
        return parsedDocument == null ? "" : parsedDocument.piiContent();
    }

    public boolean extractedTextComplete() {
        return parsedDocument != null && parsedDocument.piiComplete();
    }

    private static Set<String> fingerprints(String folded) {
        var smallest = new TreeSet<Long>();
        long[] window = new long[4];
        var words = WORDS.matcher(folded);
        int position = 0;
        while (words.find()) {
            long word = hash(folded, words.start(), words.end());
            window[position++ % window.length] = word;
            if (position < window.length) continue;
            long phrase = 0xcbf29ce484222325L;
            for (int index = 0; index < window.length; index++) {
                phrase = (phrase ^ window[(position + index) % window.length]) * 0x100000001b3L;
            }
            smallest.add(phrase);
            if (smallest.size() > MAX_FINGERPRINTS) smallest.pollLast();
        }
        var result = new LinkedHashSet<String>();
        smallest.forEach(hash -> result.add(HexFormat.of().toHexDigits(hash)));
        var ids = IDENTIFIERS.matcher(folded);
        int matches = 0;
        while (matches < 32 && ids.find()) {
            String id = ids.group(2).replaceFirst("[./-]+$", "");
            if (id.length() < 4 || id.chars().noneMatch(Character::isDigit)) continue;
            String kind = switch (ids.group(1)) {
                case "договор" -> "contract";
                case "проект" -> "project";
                case "заказ" -> "order";
                default -> ids.group(1);
            };
            String key = kind + ":" + id;
            if (result.add("id:" + HexFormat.of().toHexDigits(hash(key, 0, key.length())))) matches++;
        }
        return result;
    }

    private static long hash(String text, int start, int end) {
        long value = 0xcbf29ce484222325L;
        for (int index = start; index < end; index++) {
            value = (value ^ text.charAt(index)) * 0x100000001b3L;
        }
        return value;
    }

    private DocumentText plainText() {
        byte[] value = bytes.toByteArray();
        var charset = value.length >= 2 && ((value[0] == (byte) 0xff && value[1] == (byte) 0xfe)
                || (value[0] == (byte) 0xfe && value[1] == (byte) 0xff))
                ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8;
        try {
            String content = charset.newDecoder().decode(java.nio.ByteBuffer.wrap(value)).toString();
            if (content.codePoints().anyMatch(DocumentScanner::notPlainText)) {
                return new DocumentText("", Set.of(), false);
            }
            String header = (content.startsWith("\uFEFF") ? content.substring(1) : content).stripLeading();
            if (header.startsWith("%PDF-") || header.startsWith("%!PS") || header.startsWith("{\\rtf")) {
                return new DocumentText("", Set.of(), false);
            }
            return new DocumentText(content, Set.of(), true);
        } catch (java.nio.charset.CharacterCodingException exception) {
            return new DocumentText(new String(value, charset), Set.of(), false);
        }
    }

    private static boolean notPlainText(int character) {
        return (Character.isISOControl(character) && character != '\t' && character != '\r' && character != '\n')
                || character == 0xfffd || character == 0xfffe || character == 0xffff;
    }

    private void addReference(Set<String> references, Set<String> explicitLinks, String value, boolean explicitLink) {
        String path = normalizeReference(value);
        if (path == null) return;
        references.add(path);
        if (explicitLink) explicitLinks.add(path);
    }

    private String normalizeReference(String value) {
        if (value == null) return null;
        String path = value.split("[?#]", 2)[0].strip();
        if (path.isEmpty() || path.length() > 2048 || path.startsWith("//")) return null;
        if (filesystemRoot != null && (path.startsWith("/") || path.startsWith("\\")
                || path.regionMatches(true, 0, "file:", 0, 5)
                || path.length() >= 3 && path.charAt(1) == ':' && (path.charAt(2) == '/' || path.charAt(2) == '\\'))) {
            return localAbsoluteReference(path);
        }
        if (path.indexOf(':') >= 0 && !path.startsWith("s3://") && !path.startsWith("file:///")) return null;
        return path;
    }

    private String localAbsoluteReference(String value) {
        if (value.startsWith("//") || value.startsWith("\\\\")) return null;
        try {
            Path target = value.regionMatches(true, 0, "file:", 0, 5)
                    ? Path.of(URI.create(value.replace(" ", "%20").replace('\\', '/')))
                    : filesystemRoot.getFileSystem().getPath(value);
            target = target.normalize();
            if (!target.isAbsolute() || !target.startsWith(filesystemRoot) || target.equals(filesystemRoot)) return null;
            String relative = filesystemRoot.relativize(target).toString()
                    .replace(filesystemRoot.getFileSystem().getSeparator(), "/");
            return "file://" + new URI(null, null, "/" + relative, null).getRawPath();
        } catch (IllegalArgumentException | URISyntaxException ignored) {
            return null;
        }
    }
}
