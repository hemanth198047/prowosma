package com.prowosma.backend.files;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.extractor.XSSFExcelExtractor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/**
 * Reads the words out of a stored file so the library can search inside it. Local only and free: Apache PDFBox for PDF, Apache POI for Word, Excel and PowerPoint (the
 * "x" formats), and the Tesseract program for images and scanned PDFs when it is installed on the server. Nothing in a file is run or fetched, every read has a size limit
 * and a time limit, and nothing leaves the server. The words are used for search only and are never sent to the browser.
 */
@Component
public class FileText {
    public record Result(String status, String method, String text) {}

    static final int MAX_CHARS = 100_000, MAX_BYTES = 50 * 1024 * 1024, MAX_PDF_PAGES = 300, MAX_OCR_PAGES = 10;
    static final long MAX_PIXELS = 40_000_000L;
    private static final Set<String> TEXT_EXT = Set.of("txt", "md", "csv", "json", "log", "tsv");
    private static final Set<String> IMAGE_EXT = Set.of("png", "jpg", "jpeg", "gif", "bmp", "tif", "tiff");
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r, "file-text"); t.setDaemon(true); return t; });

    @Value("${app.files.ocr.enabled:true}") private boolean ocrEnabled;
    @Value("${app.files.ocr.command:tesseract}") private String ocrCommand;
    @Value("${app.files.ocr.lang:eng}") private String ocrLang;
    @Value("${app.files.ocr.timeout-seconds:60}") private int ocrTimeout;
    @Value("${app.files.extract.timeout-seconds:90}") private int extractTimeout;
    private volatile Boolean ocrFound;

    static String ext(String name) { String n = name == null ? "" : name.toLowerCase(Locale.ROOT); return n.contains(".") ? n.substring(n.lastIndexOf('.') + 1) : ""; }

    /** Whether this kind of file can be read for search at all (images and scanned PDFs also need OCR on the server). */
    static boolean supported(String name, String contentType) {
        String e = ext(name); return TEXT_EXT.contains(e) || IMAGE_EXT.contains(e) || Set.of("pdf", "docx", "xlsx", "pptx").contains(e);
    }
    static boolean isImage(String name) { return IMAGE_EXT.contains(ext(name)); }

    public boolean ocrAvailable() {
        if (!ocrEnabled) return false;
        Boolean f = ocrFound;
        if (f == null) {
            boolean ok;
            try { Process p = new ProcessBuilder(ocrCommand, "--version").redirectErrorStream(true).start(); p.getInputStream().readAllBytes(); ok = p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0; if (!ok) p.destroyForcibly(); }
            catch (IOException | InterruptedException e) { ok = false; }
            ocrFound = f = ok;
        }
        return f;
    }

    /** Reads the text of one stored file. Never throws; the status says what happened. */
    public Result extract(byte[] data, String name, String contentType) {
        if (data == null || data.length == 0) return new Result("EMPTY", null, null);
        if (data.length > MAX_BYTES) return new Result("TOO_LARGE", null, null);
        Future<Result> f = POOL.submit(() -> run(data, name));
        try { return f.get(extractTimeout, TimeUnit.SECONDS); }
        catch (TimeoutException e) { f.cancel(true); return new Result("FAILED", null, null); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); f.cancel(true); return new Result("FAILED", null, null); }
        catch (ExecutionException e) { return new Result("FAILED", null, null); }
    }

    private Result run(byte[] data, String name) {
        String e = ext(name);
        try {
            if (TEXT_EXT.contains(e)) return finish(decodeText(data), "TEXT");
            if (e.equals("pdf")) return pdf(data);
            if (e.equals("docx")) { try (XWPFDocument d = new XWPFDocument(new ByteArrayInputStream(data)); XWPFWordExtractor x = new XWPFWordExtractor(d)) { return finish(x.getText(), "WORD"); } }
            if (e.equals("xlsx")) { try (XSSFWorkbook w = new XSSFWorkbook(new ByteArrayInputStream(data)); XSSFExcelExtractor x = new XSSFExcelExtractor(w)) { x.setIncludeSheetNames(true); x.setFormulasNotResults(false); return finish(x.getText(), "SHEET"); } }
            if (e.equals("pptx")) return finish(slides(data), "SLIDES");
            if (IMAGE_EXT.contains(e)) {
                if (!ocrAvailable()) return new Result("OCR_UNAVAILABLE", null, null);
                BufferedImage img = readImage(data); if (img == null) return new Result("UNSUPPORTED", null, null);
                return finish(ocr(List.of(img)), "OCR");
            }
            return new Result("UNSUPPORTED", null, null);
        } catch (TooLarge t) { return new Result("TOO_LARGE", null, null); }
        catch (InvalidPasswordException p) { return new Result("ENCRYPTED", null, null); }
        catch (org.apache.poi.EncryptedDocumentException p) { return new Result("ENCRYPTED", null, null); }
        catch (Exception | StackOverflowError | OutOfMemoryError x) { return new Result("FAILED", null, null); }
    }

    private static final class TooLarge extends RuntimeException { TooLarge() { super(null, null, false, false); } }

    private static Result finish(String text, String method) {
        String t = text == null ? "" : text.replace('\u0000', ' ').replaceAll("[ \\t\\x0B\\f\\r]+", " ").replaceAll("\\n\\s*\\n+", "\n").trim();
        if (t.isEmpty()) return new Result("EMPTY", method, null);
        return new Result("INDEXED", method, t.length() > MAX_CHARS ? t.substring(0, MAX_CHARS) : t);
    }

    private static String decodeText(byte[] b) {
        try { return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString(); }
        catch (CharacterCodingException e) { return new String(b, StandardCharsets.ISO_8859_1); }
    }

    private static String slides(byte[] data) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (XMLSlideShow show = new XMLSlideShow(new ByteArrayInputStream(data))) {
            for (XSLFSlide s : show.getSlides()) { for (XSLFShape sh : s.getShapes()) if (sh instanceof XSLFTextShape t && t.getText() != null) sb.append(t.getText()).append('\n'); if (sb.length() > MAX_CHARS * 2) break; }
        }
        return sb.toString();
    }

    private Result pdf(byte[] data) throws IOException, InterruptedException {
        try (PDDocument d = Loader.loadPDF(data)) {
            PDFTextStripper st = new PDFTextStripper(); st.setEndPage(Math.min(d.getNumberOfPages(), MAX_PDF_PAGES));
            String text = st.getText(d);
            if (text != null && text.replaceAll("\\s+", "").length() >= 20) return finish(text, "PDF");
            // very little text: probably scanned pages, so read the first few as pictures
            if (d.getNumberOfPages() == 0) return new Result("EMPTY", "PDF", null);
            if (!ocrAvailable()) return new Result("OCR_UNAVAILABLE", null, null);
            PDFRenderer r = new PDFRenderer(d); List<BufferedImage> pages = new ArrayList<>();
            for (int i = 0; i < Math.min(d.getNumberOfPages(), MAX_OCR_PAGES); i++) {
                var box = d.getPage(i).getMediaBox(); if ((double) box.getWidth() * box.getHeight() > 20_000_000) throw new TooLarge();
                pages.add(r.renderImageWithDPI(i, 200, ImageType.GRAY));
            }
            return finish(ocr(pages), "OCR");
        }
    }

    private static BufferedImage readImage(byte[] data) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> it = ImageIO.getImageReaders(in); if (!it.hasNext()) return null;
            ImageReader r = it.next();
            try { r.setInput(in, true, true); if ((long) r.getWidth(0) * r.getHeight(0) > MAX_PIXELS) throw new TooLarge(); return r.read(0); } finally { r.dispose(); }
        }
    }

    private String ocr(List<BufferedImage> images) throws IOException, InterruptedException {
        Path dir = Files.createTempDirectory("ocr"); StringBuilder out = new StringBuilder();
        try {
            for (int i = 0; i < images.size(); i++) {
                Path png = dir.resolve("p" + i + ".png"); ImageIO.write(images.get(i), "png", png.toFile());
                ProcessBuilder pb = new ProcessBuilder(ocrCommand, png.toString(), "stdout", "-l", ocrLang); pb.directory(dir.toFile()); pb.environment().put("OMP_THREAD_LIMIT", "1"); pb.redirectError(ProcessBuilder.Redirect.DISCARD);
                Process p = pb.start();
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                Thread reader = new Thread(() -> { try (InputStream in = p.getInputStream()) { byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0 && buf.size() < 400_000) buf.write(b, 0, n); } catch (IOException ignored) { /* process ended */ } });
                reader.setDaemon(true); reader.start();
                if (!p.waitFor(ocrTimeout, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("OCR timed out"); }
                reader.join(2000);
                out.append(buf.toString(StandardCharsets.UTF_8)).append('\n');
                if (out.length() > MAX_CHARS) break;
            }
        } finally { try (var s = Files.walk(dir)) { s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); } }
        return out.toString();
    }
}
