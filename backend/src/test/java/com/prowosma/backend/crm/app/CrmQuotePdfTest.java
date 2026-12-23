package com.prowosma.backend.crm.app;

import com.prowosma.backend.crm.model.CrmQuote;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** The quote PDF prints what the server stored, survives odd characters and long quotes, and claims nothing. */
class CrmQuotePdfTest {
    private CrmQuote quote(int lines) {
        CrmQuote q = new CrmQuote(); q.setNumber("Q-2027-0007"); q.setTitle("Studio package"); q.setStatus("APPROVED"); q.setCurrency("INR");
        q.setSubtotal(new BigDecimal("1500000.00")); q.setTaxTotal(new BigDecimal("270000.00")); q.setTotal(new BigDecimal("1770000.00")); q.setDiscountTotal(new BigDecimal("50000"));
        q.setTerms("Payment within 30 days.\nPrices in INR \u20B9 only.");
        for (int i = 1; i <= lines; i++) {
            CrmQuote.Line l = new CrmQuote.Line(); l.setDescription("Item " + i + " \u2014 camera crew"); l.setQuantity(new BigDecimal("2")); l.setUnitPrice(new BigDecimal("1000.50"));
            l.setNetAmount(new BigDecimal("2001.00")); l.setTaxPct(new BigDecimal("18")); q.getLines().add(l);
        }
        return q;
    }
    private String text(byte[] pdf, int[] pages) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf)) { pages[0] = d.getNumberOfPages(); return new PDFTextStripper().getText(d); }
    }

    @Test void printsTheStoredNumbers() throws Exception {
        int[] pages = new int[1];
        String t = text(new CrmQuotePdf().render(quote(2), "Acme Films"), pages);
        assertThat(t).contains("Quote Q-2027-0007").contains("For: Acme Films").contains("1770000.00").contains("270000.00").contains("2001.00").contains("1000.50");
        assertThat(pages[0]).isEqualTo(1);
    }

    @Test void charactersTheBuiltInFontCannotDrawAreReplacedNotFatal() throws Exception {
        int[] pages = new int[1];
        String t = text(new CrmQuotePdf().render(quote(1), null), pages);
        assertThat(t).contains("Prices in INR ? only.");
    }

    @Test void aLongQuoteContinuesOnMorePages() throws Exception {
        int[] pages = new int[1];
        String t = text(new CrmQuotePdf().render(quote(120), null), pages);
        assertThat(pages[0]).isGreaterThan(1);
        assertThat(t).contains("Item 120").contains("Total (INR): 1770000.00");
    }
}
