package com.prowosma.backend.forms;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.DataOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Scans through a ClamAV daemon (clamd) using its INSTREAM command. It is used only when {@code app.forms.clamav.host} is set; with no host every file is reported
 * NOT_SCANNED and stays in quarantine. If the daemon can't be reached the verdict is ERROR, never CLEAN.
 */
@Component
public class ClamAvScanner implements FormScanner {
    private final String host; private final int port; private final int timeoutMs;

    public ClamAvScanner(@Value("${app.forms.clamav.host:}") String host, @Value("${app.forms.clamav.port:3310}") int port, @Value("${app.forms.clamav.timeout-ms:15000}") int timeoutMs) {
        this.host = host; this.port = port; this.timeoutMs = timeoutMs;
    }

    @Override public Verdict scan(byte[] data) {
        if (host == null || host.isBlank()) return Verdict.NOT_SCANNED;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs); s.setSoTimeout(timeoutMs);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int off = 0; off < data.length; off += 8192) {
                int n = Math.min(8192, data.length - off);
                out.write(ByteBuffer.allocate(4).putInt(n).array()); out.write(data, off, n);
            }
            out.write(new byte[]{0, 0, 0, 0}); out.flush();
            InputStream in = s.getInputStream();
            String reply = new String(in.readAllBytes(), StandardCharsets.US_ASCII).replace("\0", "").trim();
            if (reply.endsWith("OK")) return Verdict.CLEAN;
            if (reply.endsWith("FOUND")) return Verdict.INFECTED;
            return Verdict.ERROR;
        } catch (Exception e) { return Verdict.ERROR; }
    }
}
