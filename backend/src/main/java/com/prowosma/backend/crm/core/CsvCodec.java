package com.prowosma.backend.crm.core;

import java.util.ArrayList;
import java.util.List;

/** Reads and writes CSV (RFC 4180: quoted fields, doubled quotes, line breaks inside quotes). Export neutralises spreadsheet formulas. */
public final class CsvCodec {
    private CsvCodec() {}

    public static final int MAX_ROWS = 5000;
    public static final int MAX_COLUMNS = 60;

    public static List<List<String>> parse(String text) {
        if (text == null) return List.of();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false, any = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') { if (i + 1 < text.length() && text.charAt(i + 1) == '"') { cell.append('"'); i++; } else quoted = false; }
                else cell.append(c);
            } else if (c == '"' && cell.length() == 0) { quoted = true; any = true; }
            else if (c == ',') { row.add(cell.toString()); cell.setLength(0); any = true; }
            else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                if (any || cell.length() > 0) { row.add(cell.toString()); rows.add(row); }
                row = new ArrayList<>(); cell.setLength(0); any = false;
                if (rows.size() > MAX_ROWS + 1) throw new IllegalArgumentException("That file has more than " + MAX_ROWS + " rows. Split it and import in parts.");
            } else { cell.append(c); any = true; }
            if (row.size() > MAX_COLUMNS) throw new IllegalArgumentException("That file has more than " + MAX_COLUMNS + " columns.");
        }
        if (quoted) throw new IllegalArgumentException("A quoted value is never closed. Check the quotes in the file.");
        if (any || cell.length() > 0) { row.add(cell.toString()); rows.add(row); }
        if (rows.size() > MAX_ROWS + 1) throw new IllegalArgumentException("That file has more than " + MAX_ROWS + " rows. Split it and import in parts.");
        return rows;
    }

    /** A cell that starts with = + - @ (or a tab/CR) would run as a formula in Excel; a leading apostrophe makes it plain text. */
    public static String safe(String s) {
        if (s == null) return "";
        return !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0 ? "'" + s : s;
    }

    public static String toCsv(List<List<String>> rows) {
        StringBuilder b = new StringBuilder();
        for (List<String> r : rows) {
            for (int i = 0; i < r.size(); i++) {
                if (i > 0) b.append(',');
                String v = safe(r.get(i));
                boolean needs = v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r");
                b.append(needs ? "\"" + v.replace("\"", "\"\"") + "\"" : v);
            }
            b.append("\r\n");
        }
        return b.toString();
    }
}
