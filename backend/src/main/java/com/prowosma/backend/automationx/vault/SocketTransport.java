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
