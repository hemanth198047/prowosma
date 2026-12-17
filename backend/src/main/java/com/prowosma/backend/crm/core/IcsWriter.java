package com.prowosma.backend.crm.core;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Writes an iCalendar (RFC 5545) file: escaped text, 75-byte line folding, CRLF line ends. Pure. */
public final class IcsWriter {
    private IcsWriter() {}
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** Either {@code start} (a time, lasting {@code minutes}) or {@code allDay} (a date) is set. */
    public record Event(String uid, String summary, String description, Instant start, int minutes, LocalDate allDay) {}

    public static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n");
    }

    /** Lines longer than 75 bytes continue on the next line after a single space. Never splits inside a multi-byte character. */
    static String fold(String line) {
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= 75) return line;
        StringBuilder out = new StringBuilder(); int count = 0; boolean first = true;
        for (int i = 0; i < line.length(); ) {
            int cp = line.codePointAt(i); String ch = new String(Character.toChars(cp)); int len = ch.getBytes(StandardCharsets.UTF_8).length;
            int limit = first ? 75 : 74;
            if (count + len > limit) { out.append("\r\n "); count = 0; first = false; }
            out.append(ch); count += len; i += Character.charCount(cp);
        }
        return out.toString();
    }

    public static String calendar(String productName, List<Event> events, Instant now) {
        StringBuilder b = new StringBuilder();
        b.append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//").append(escape(productName)).append("//CRM//EN\r\nCALSCALE:GREGORIAN\r\nMETHOD:PUBLISH\r\n");
        for (Event e : events) {
            b.append("BEGIN:VEVENT\r\n");
            b.append(fold("UID:" + escape(e.uid()))).append("\r\n");
            b.append("DTSTAMP:").append(UTC.format(now)).append("\r\n");
            if (e.allDay() != null) b.append("DTSTART;VALUE=DATE:").append(DAY.format(e.allDay())).append("\r\n").append("DTEND;VALUE=DATE:").append(DAY.format(e.allDay().plusDays(1))).append("\r\n");
            else b.append("DTSTART:").append(UTC.format(e.start())).append("\r\n").append("DTEND:").append(UTC.format(e.start().plusSeconds(60L * Math.max(1, e.minutes())))).append("\r\n");
            b.append(fold("SUMMARY:" + escape(e.summary()))).append("\r\n");
            if (e.description() != null && !e.description().isBlank()) b.append(fold("DESCRIPTION:" + escape(e.description()))).append("\r\n");
            b.append("END:VEVENT\r\n");
        }
        return b.append("END:VCALENDAR\r\n").toString();
    }
}
