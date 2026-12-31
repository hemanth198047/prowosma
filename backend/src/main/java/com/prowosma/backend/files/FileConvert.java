package com.prowosma.backend.files;

import com.prowosma.backend.ops.OpsContext;
import com.prowosma.backend.ops.OpsException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Makes a copy of a file in another format. The original is never changed: the result is a new file in the same folder that remembers where it came from. Pictures and plain
 * text become PDF with PDFBox, pictures become PNG or JPG with the JDK, PDF and Office files become plain text with the same reader search uses, and Office files become PDF
 * with LibreOffice when it is installed on the server. Every conversion is size-limited and time-limited and runs in a throw-away folder with no network use of its own.
 */
@Service
public class FileConvert {
    static final int MAX_BYTES = 25 * 1024 * 1024, MAX_PDF_PAGES = 200;
    private static final Set<String> IMG = Set.of("png", "jpg", "jpeg", "gif", "bmp"), TXT = Set.of("txt", "md", "csv", "log", "json", "tsv"), OFFICE = Set.of("docx", "xlsx", "pptx", "odt", "ods", "odp", "rtf", "doc", "xls", "ppt");
    private static volatile Boolean officeFound;

    private final MongoTemplate mongo; private final FilesService files; private final FileText text;
    public FileConvert(MongoTemplate mongo, FilesService files, FileText text) { this.mongo = mongo; this.files = files; this.text = text; }

    static boolean officeAvailable() {
        Boolean f = officeFound;
        if (f == null) {
            boolean ok;
            try { Process p = new ProcessBuilder("soffice", "--version").redirectErrorStream(true).start(); p.getInputStream().readAllBytes(); ok = p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0; if (!ok) p.destroyForcibly(); }
            catch (IOException | InterruptedException e) { ok = false; }
            officeFound = f = ok;
        }
        return f;
    }

    /** What a file can be turned into. */
    public static List<String> targets(String name) {
        String e = FileText.ext(name); List<String> t = new ArrayList<>();
        if (IMG.contains(e)) { t.add("pdf"); if (!e.equals("png")) t.add("png"); if (!e.equals("jpg") && !e.equals("jpeg")) t.add("jpg"); }
        if (TXT.contains(e)) t.add("pdf");
        if (OFFICE.contains(e)) t.add("pdf");
        if (Set.of("pdf", "docx", "xlsx", "pptx").contains(e)) t.add("txt");
        return t;
    }

    public Map<String, Object> convert(OpsContext.Ctx c, String id, String to, Integer versionNo) {
        FileItem it = files.requireItem(c, id, 2);
        String target = to == null ? "" : to.trim().toLowerCase(Locale.ROOT);
        if (!targets(it.getName()).contains(target)) throw OpsException.invalid("UNSUPPORTED_CONVERSION", "That file can't be converted to " + (target.isEmpty() ? "that" : target) + ". It can become: " + (targets(it.getName()).isEmpty() ? "nothing" : String.join(", ", targets(it.getName()))) + ".");
        FileItem.Ver v = versionNo == null ? it.current() : it.getVersions().stream().filter(x -> x.getNumber() == versionNo).findFirst().orElseThrow(() -> OpsException.notFound("version"));
        if (v.getSize() > MAX_BYTES) throw OpsException.invalid("TOO_LARGE", "Files over 25 MB can't be converted here.");
        byte[] data;
        try (InputStream in = files.storage().openStream(v.getStoredName())) { data = in.readNBytes(MAX_BYTES + 1); } catch (IOException e) { throw OpsException.notFound("stored file"); }
        String e = FileText.ext(it.getName()); byte[] out; String ct;
        try {
            switch (target) {
                case "pdf" -> { out = IMG.contains(e) ? imageToPdf(data, e) : TXT.contains(e) ? textToPdf(data) : officeToPdf(data, e); ct = "application/pdf"; }
                case "png" -> { out = reencode(data, "png"); ct = "image/png"; }
                case "jpg" -> { out = reencode(data, "jpg"); ct = "image/jpeg"; }
                default -> {
                    FileText.Result r = text.extract(data, it.getName(), v.getContentType());
                    if (r.text() == null) throw OpsException.conflict("NO_TEXT", switch (r.status()) { case "OCR_UNAVAILABLE" -> "This looks like a scan, and text recognition isn't installed on the server."; case "ENCRYPTED" -> "This file is password-protected."; case "EMPTY" -> "No text was found in this file."; default -> "The text couldn't be read from this file."; });
                    out = r.text().getBytes(StandardCharsets.UTF_8); ct = "text/plain";
                }
            }
        } catch (IOException x) { throw OpsException.conflict("CONVERSION_FAILED", "That file couldn't be converted: " + (x.getMessage() == null ? "unreadable" : x.getMessage())); }
        String base = it.getName().contains(".") ? it.getName().substring(0, it.getName().lastIndexOf('.')) : it.getName();
        String name = freeName(c, it, base, target);
        Map<String, Object> created = files.upload(c, new MemoryFile(name, ct, out), it.getFolderId(), "Converted from " + it.getName() + " (version " + v.getNumber() + ")", it.getCategory(), it.getTags());
        Map<String, Object> from = new LinkedHashMap<>(); from.put("fileId", it.getId()); from.put("fileName", it.getName()); from.put("version", v.getNumber()); from.put("sha256", v.getSha256()); from.put("by", c.email()); from.put("at", Instant.now().toString());
        mongo.updateFirst(Query.query(Criteria.where("_id").is(created.get("id"))), new Update().set("convertedFrom", from), FileItem.class);
        created.put("convertedFrom", from);
        FileAudit.log(mongo, c, it.getId(), "CONVERTED", it.getName() + " v" + v.getNumber() + " to " + target + " as " + name);
        return created;
    }

    private String freeName(OpsContext.Ctx c, FileItem src, String base, String ext) {
        String n = base + "." + ext;
        for (int i = 1; i < 100; i++) {
            Criteria q = Criteria.where("organizationId").is(c.org()).and("deleted").is(false).and("folderId").is(src.getFolderId()).and("name").regex("^" + java.util.regex.Pattern.quote(n) + "$", "i");
            if (src.getFolderId() == null) q = q.and("createdBy").is(c.email());
            if (!mongo.exists(Query.query(q), FileItem.class)) return n;
            n = base + " (converted" + (i > 1 ? " " + i : "") + ")." + ext;
        }
        throw OpsException.conflict("NAME_EXISTS", "Too many converted copies already exist.");
    }

    private static BufferedImage image(byte[] data) throws IOException {
        try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            var it = ImageIO.getImageReaders(in); if (!it.hasNext()) throw new IOException("not a readable picture");
            var r = it.next();
            try { r.setInput(in, true, true); if ((long) r.getWidth(0) * r.getHeight(0) > FileText.MAX_PIXELS) throw new IOException("picture is too large"); return r.read(0); } finally { r.dispose(); }
        }
    }

    private static byte[] reencode(byte[] data, String fmt) throws IOException {
        BufferedImage src = image(data); BufferedImage img = src;
        if (fmt.equals("jpg")) { img = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB); var g = img.createGraphics(); g.drawImage(src, 0, 0, java.awt.Color.WHITE, null); g.dispose(); }
        ByteArrayOutputStream o = new ByteArrayOutputStream(); if (!ImageIO.write(img, fmt.equals("jpg") ? "jpeg" : "png", o)) throw new IOException("picture can't be written as " + fmt); return o.toByteArray();
    }

    private static byte[] imageToPdf(byte[] data, String ext) throws IOException {
        BufferedImage img = image(data);
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            PDImageXObject x = ext.equals("jpg") || ext.equals("jpeg") ? JPEGFactory.createFromImage(d, img) : LosslessFactory.createFromImage(d, img);
            float w = img.getWidth(), h = img.getHeight(), s = Math.min(1f, Math.min(595f / w, 842f / h));
            PDPage p = new PDPage(new PDRectangle(w * s, h * s)); d.addPage(p);
            try (PDPageContentStream cs = new PDPageContentStream(d, p)) { cs.drawImage(x, 0, 0, w * s, h * s); }
            d.save(o); return o.toByteArray();
        }
    }

    private static byte[] textToPdf(byte[] data) throws IOException {
        String t; try { t = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString(); } catch (java.nio.charset.CharacterCodingException e) { t = new String(data, StandardCharsets.ISO_8859_1); }
        List<String> lines = new ArrayList<>();
        for (String raw : t.replace("\r", "").replace("\t", "    ").split("\n", -1)) {
            String s = raw.chars().map(ch -> ch >= 32 && ch < 127 || ch >= 160 && ch < 256 ? ch : '?').collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
            if (s.isEmpty()) lines.add(""); else for (int i = 0; i < s.length(); i += 95) lines.add(s.substring(i, Math.min(s.length(), i + 95)));
        }
        if (lines.size() > MAX_PDF_PAGES * 60) throw new IOException("the text is longer than " + MAX_PDF_PAGES + " pages");
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.COURIER);
            for (int i = 0; i < Math.max(1, lines.size()); i += 60) {
                PDPage p = new PDPage(PDRectangle.A4); d.addPage(p);
                try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                    cs.beginText(); cs.setFont(font, 9); cs.setLeading(12); cs.newLineAtOffset(40, 800);
                    for (int j = i; j < Math.min(lines.size(), i + 60); j++) { cs.showText(lines.get(j)); cs.newLine(); }
                    cs.endText();
                }
            }
            d.save(o); return o.toByteArray();
        }
    }

    private static byte[] officeToPdf(byte[] data, String ext) throws IOException {
        if (!officeAvailable()) throw new IOException("Office-to-PDF conversion needs LibreOffice, which isn't installed on this server");
        Path dir = Files.createTempDirectory("conv");
        try {
            Path in = dir.resolve("in." + ext), out = dir.resolve("out"); Files.write(in, data); Files.createDirectory(out);
            ProcessBuilder pb = new ProcessBuilder("soffice", "--headless", "--norestore", "--nolockcheck", "--nodefault", "-env:UserInstallation=" + dir.resolve("profile").toUri(), "--convert-to", "pdf", "--outdir", out.toString(), in.toString());
            pb.directory(dir.toFile()); pb.redirectErrorStream(true); pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            Process p = pb.start();
            try { if (!p.waitFor(120, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("the conversion took too long"); } } catch (InterruptedException e) { p.destroyForcibly(); Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
            Path pdf = out.resolve("in.pdf"); if (!Files.exists(pdf) || Files.size(pdf) > 100L * 1024 * 1024) throw new IOException("the converter produced nothing");
            byte[] b = Files.readAllBytes(pdf); if (b.length < 5 || !new String(b, 0, 4, StandardCharsets.ISO_8859_1).equals("%PDF")) throw new IOException("the converter produced something that is not a PDF");
            try (PDDocument d = Loader.loadPDF(b)) { if (d.getNumberOfPages() > 2000) throw new IOException("the result is too long"); }
            return b;
        } finally { try (var s = Files.walk(dir)) { s.sorted(Comparator.reverseOrder()).forEach(q -> q.toFile().delete()); } }
    }
}
