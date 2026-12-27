package com.prowosma.backend.util;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TablePdfTest {
    private static String text(byte[] pdf) throws Exception { try (PDDocument d = Loader.loadPDF(pdf)) { return new PDFTextStripper().getText(d).replaceAll("\\s+", ""); } }
    private static int pages(byte[] pdf) throws Exception { try (PDDocument d = Loader.loadPDF(pdf)) { return d.getNumberOfPages(); } }

    @Test void longTextAndNumbersAreWrappedNeverCutAndNotesStayOnThePage() throws Exception {
        String def = "Quantity on hand times weighted average cost, summed over every item and every warehouse in the workspace, valued at what each unit cost when it arrived and not at the selling price";
        String note = "Only the numbers you are allowed to see are shown here and nothing else, and the figures are as of the day this file was made and may differ from later figures.";
        byte[] pdf = TablePdf.build("Overview", List.of(note), List.of("Metric", "Value", "How"), List.of(List.of("Stock value", "123,456,789,012,345.67", def)));
        String t = text(pdf);
        assertThat(t).contains("123,456,789,012,345.67".replace(" ", "")).contains(def.replace(" ", "")).contains(note.replace(" ", ""));
    }

    @Test void aWordWiderThanItsColumnIsSplitButKeptWhole() throws Exception {
        String longWord = "A".repeat(200);
        String t = text(TablePdf.build("T", List.of(), List.of("a", "b", "c", "d", "e", "f"), List.of(List.of(longWord, "x", "x", "x", "x", "x"))));
        assertThat(t).contains(longWord);
    }

    @Test void charactersTheFontCannotPrintBecomeAQuestionMarkAndNeverBreakTheFile() throws Exception {
        String t = text(TablePdf.build("T\u0085\u009f\u20ac", List.of("n\u0000ote"), List.of("c"), List.of(List.of("a\u0085b\u4e2dc\uD83D\uDE00d"))));
        assertThat(t).contains("a?b?c??d").contains("T???").contains("n?ote");
    }

    @Test void manyRowsGoOverSeveralPagesWithTheHeaderOnEach() throws Exception {
        List<List<String>> rows = new ArrayList<>(); for (int i = 0; i < 200; i++) rows.add(List.of("row" + i, "v" + i));
        byte[] pdf = TablePdf.build("T", List.of(), List.of("Name", "Value"), rows);
        assertThat(pages(pdf)).isGreaterThan(2);
        assertThat(text(pdf)).contains("row0").contains("row199");
        try (PDDocument d = Loader.loadPDF(pdf)) { PDFTextStripper s = new PDFTextStripper(); s.setStartPage(2); s.setEndPage(2); assertThat(s.getText(d)).contains("Name"); }
    }
}
