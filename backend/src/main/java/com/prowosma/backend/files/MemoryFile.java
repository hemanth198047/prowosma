package com.prowosma.backend.files;

import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;

/** A file made by the server (a conversion result, or one read out of a backup) handed to the same storage path as an upload, so it is scanned and limited the same way. */
final class MemoryFile implements MultipartFile {
    private final String name, type; private final byte[] bytes; private final Path path; private final long size;
    MemoryFile(String name, String type, byte[] bytes) { this.name = name; this.type = type; this.bytes = bytes; this.path = null; this.size = bytes.length; }
    MemoryFile(String name, String type, Path path) throws IOException { this.name = name; this.type = type; this.bytes = null; this.path = path; this.size = Files.size(path); }
    public String getName() { return "file"; }
    public String getOriginalFilename() { return name; }
    public String getContentType() { return type; }
    public boolean isEmpty() { return size == 0; }
    public long getSize() { return size; }
    public byte[] getBytes() throws IOException { return bytes != null ? bytes : Files.readAllBytes(path); }
    public InputStream getInputStream() throws IOException { return bytes != null ? new ByteArrayInputStream(bytes) : Files.newInputStream(path); }
    public void transferTo(File dest) throws IOException { Files.write(dest.toPath(), getBytes()); }
}
