package com.trustworthyq.agents.collection.service;

import javax.xml.stream.XMLStreamReader;
import java.util.ArrayList;
import java.util.List;

import static com.trustworthyq.agents.pii.service.PiiDetector.CELL_BOUNDARY;
import static com.trustworthyq.agents.pii.service.PiiDetector.NUMERIC_CELL;
import static javax.xml.stream.XMLStreamConstants.*;

/** Reads worksheet values for PII scanning without changing document-link or fingerprint extraction. */
final class SpreadsheetPiiText {
    private final List<String> sharedStrings = new ArrayList<>();
    private final List<Cell> cells = new ArrayList<>();
    private final StringBuilder value = new StringBuilder();
    private boolean readingValue;
    private String cellType;
    private boolean inCell;
    private boolean sharedTable;
    private boolean hasWorksheet;

    boolean startEntry(String path) {
        sharedTable = "xl/sharedStrings.xml".equals(path);
        boolean worksheet = path.startsWith("xl/worksheets/") && path.indexOf('/', "xl/worksheets/".length()) < 0
                && path.endsWith(".xml");
        hasWorksheet |= worksheet;
        return sharedTable || worksheet;
    }

    void read(XMLStreamReader reader, int event) {
        if (event == CHARACTERS || event == CDATA) {
            if (readingValue) value.append(reader.getText());
            return;
        }
        if (event != START_ELEMENT && event != END_ELEMENT) return;
        String element = reader.getLocalName();
        if (event == START_ELEMENT) {
            if ((sharedTable && element.equals("si")) || (!sharedTable && element.equals("c"))) {
                value.setLength(0);
                inCell = true;
                readingValue = false;
                cellType = reader.getAttributeValue(null, "t");
            } else if (inCell && !readingValue && (element.equals("t") || (!sharedTable && element.equals("v")))) {
                readingValue = true;
            }
        } else if (element.equals("t") || element.equals("v")) {
            readingValue = false;
        } else if (sharedTable && element.equals("si")) {
            sharedStrings.add(value.toString());
            inCell = false;
        } else if (!sharedTable && element.equals("c")) {
            if (!value.isEmpty()) cells.add(new Cell(cellType, value.toString()));
            inCell = false;
        }
    }

    Result finish(int maxText) {
        StringBuilder text = new StringBuilder();
        boolean complete = hasWorksheet;
        for (Cell cell : cells) {
            var value = switch (cell.type) {
                case "s" -> resolve(cell.value);
                case "inlineStr", "str" -> cell.value;
                case "n" -> cell.value.length() >= 10 && cell.value.length() <= 12
                        && cell.value.chars().allMatch(c -> c >= '0' && c <= '9') ? cell.value : "";
                default -> "";
            };
            if (value == null) {
                complete = false;
                continue;
            }
            if (value.isEmpty()) continue;
            boolean numeric = cell.type.equals("n");
            if (value.length() + (numeric ? 2 : 1) > maxText - text.length()) return new Result(text.toString(), false);
            if (numeric) text.append(NUMERIC_CELL);
            text.append(value).append(CELL_BOUNDARY);
        }
        return new Result(text.toString(), complete);
    }

    private String resolve(String index) {
        try {
            int position = Integer.parseInt(index);
            return position >= 0 && position < sharedStrings.size() ? sharedStrings.get(position) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    record Result(String text, boolean complete) {}
    private record Cell(String type, String value) {
        Cell {
            if (type == null) type = "n";
        }
    }
}
