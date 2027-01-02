package com.prowosma.backend.automationx.vault;

import org.springframework.stereotype.Component;

import javax.net.ssl.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Plain HTTPS over a socket opened to the already-checked address, with the host name used for the certificate check and SNI. Only the status line is read:
 * the response is never stored, and no redirect is followed. Timeouts are short.
 */
@Component
public class SocketTransport implements OutboundHttp.Transport {
    /** GET with the body read (chunked or plain), capped at MAX_REPLY bytes. */
    @Override public OutboundHttp.Reply get(OutboundHttp.Request r) throws IOException { return exchange(r); }

    /** POST with a body (form or JSON), returning the status and at most MAX_REPLY bytes of the answer. Used by the payment adapter, which must read the provider's decision. */
    @Override public OutboundHttp.Reply post(OutboundHttp.Request r) throws IOException { return exchange(r); }

    private OutboundHttp.Reply exchange(OutboundHttp.Request r) throws IOException {
        try (Socket raw = new Socket()) {
            raw.connect(new InetSocketAddress(r.address(), r.port()), 5000);
            try (SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, r.host(), r.port(), true)) {
                SSLParameters p = ssl.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                p.setServerNames(List.of(new SNIHostName(r.host())));
                p.setProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
                ssl.setSSLParameters(p);
                ssl.setSoTimeout(15_000);
                ssl.startHandshake();
                StringBuilder h = new StringBuilder(r.method() + " " + r.path() + " HTTP/1.1\r\nHost: " + r.host() + (r.port() == 443 ? "" : ":" + r.port()) + "\r\nConnection: close\r\nUser-Agent: Prowosma-DevQA\r\nAccept-Encoding: identity\r\n");
                for (Map.Entry<String, String> e : r.headers().entrySet()) {
                    if (e.getValue().contains("\r") || e.getValue().contains("\n") || e.getKey().contains("\r") || e.getKey().contains("\n")) throw new IOException("bad header");
                    h.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
                if (r.body().length > 0 || !"GET".equals(r.method())) h.append("Content-Length: ").append(r.body().length).append("\r\n");
                h.append("\r\n");
                OutputStream out = ssl.getOutputStream();
                out.write(h.toString().getBytes(StandardCharsets.ISO_8859_1)); out.write(r.body()); out.flush();
                return parse(ssl.getInputStream());
            }
        }
    }

    /** Parses status line, headers and body (Content-Length, chunked, or until close). Package-visible for tests. */
    static OutboundHttp.Reply parse(InputStream in) throws IOException {
        BufferedInputStream bin = new BufferedInputStream(in);
        String line = readLine(bin);
        if (line == null || !line.startsWith("HTTP/") || line.length() < 12) throw new IOException("no valid answer");
        int status; try { status = Integer.parseInt(line.substring(9, 12)); } catch (NumberFormatException e) { throw new IOException("no valid answer"); }
        boolean chunked = false; long length = -1; String l;
        while ((l = readLine(bin)) != null && !l.isEmpty()) {
            String low = l.toLowerCase(java.util.Locale.ROOT);
            if (low.startsWith("transfer-encoding:") && low.contains("chunked")) chunked = true;
            if (low.startsWith("content-length:")) { try { length = Long.parseLong(low.substring(15).trim()); } catch (NumberFormatException ignored) { } }
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int max = OutboundHttp.MAX_REPLY;
        if (chunked) {
            while (true) {
                String size = readLine(bin); if (size == null) break;
                int semi = size.indexOf(';'); if (semi >= 0) size = size.substring(0, semi);
                long n; try { n = Long.parseLong(size.trim(), 16); } catch (NumberFormatException e) { throw new IOException("bad chunk"); }
                if (n == 0) break;
                if (body.size() + n > max) throw new IOException("answer too large");
                byte[] buf = bin.readNBytes((int) n); body.write(buf); readLine(bin);
            }
        } else if (length >= 0) {
            if (length > max) throw new IOException("answer too large");
            body.write(bin.readNBytes((int) length));
        } else {
            byte[] buf = bin.readNBytes(max + 1); if (buf.length > max) throw new IOException("answer too large"); body.write(buf);
        }
        return new OutboundHttp.Reply(status, body.toString(StandardCharsets.UTF_8));
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder(); int c;
        while ((c = in.read()) != -1) { if (c == '\n') break; if (c != '\r') sb.append((char) c); if (sb.length() > 8192) throw new IOException("line too long"); }
        return c == -1 && sb.length() == 0 ? null : sb.toString();
    }

    @Override public int send(OutboundHttp.Request r) throws IOException {
        try (Socket raw = new Socket()) {
            raw.connect(new InetSocketAddress(r.address(), r.port()), 5000);
            try (SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(raw, r.host(), r.port(), true)) {
                SSLParameters p = ssl.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");      // the certificate must be valid for the host name
                p.setServerNames(List.of(new SNIHostName(r.host())));
                p.setProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
                ssl.setSSLParameters(p);
                ssl.setSoTimeout(10_000);
                ssl.startHandshake();
                StringBuilder h = new StringBuilder(r.method() + " " + r.path() + " HTTP/1.1\r\nHost: " + r.host() + (r.port() == 443 ? "" : ":" + r.port()) + "\r\nConnection: close\r\nUser-Agent: Prowosma-Automation\r\nAccept: */*\r\n");
                for (Map.Entry<String, String> e : r.headers().entrySet()) {
                    if (e.getValue().contains("\r") || e.getValue().contains("\n") || e.getKey().contains("\r") || e.getKey().contains("\n")) throw new IOException("bad header");
                    h.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
                if (r.body().length > 0 || !"GET".equals(r.method())) h.append("Content-Length: ").append(r.body().length).append("\r\n");
                h.append("\r\n");
                OutputStream out = ssl.getOutputStream();
                out.write(h.toString().getBytes(StandardCharsets.ISO_8859_1)); out.write(r.body()); out.flush();
                String line = new BufferedReader(new InputStreamReader(ssl.getInputStream(), StandardCharsets.ISO_8859_1)).readLine();
                if (line == null || !line.startsWith("HTTP/") || line.length() < 12) throw new IOException("no valid answer");
                try { return Integer.parseInt(line.substring(9, 12)); } catch (NumberFormatException e) { throw new IOException("no valid answer"); }
            }
        }
    }
}
