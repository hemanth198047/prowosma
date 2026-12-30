package com.prowosma.backend.forms;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** The clamd INSTREAM exchange, against a small fake daemon on a local port (no real ClamAV is involved). */
class ClamAvScannerTest {
    /** Runs a one-shot fake clamd that answers {@code reply} and records what it was sent. */
    private static Object[] fake(String reply) throws Exception {
        ServerSocket ss = new ServerSocket(0); ByteArrayOutputStream got = new ByteArrayOutputStream();
        Thread t = new Thread(() -> {
            try (var s = ss.accept()) {
                DataInputStream in = new DataInputStream(s.getInputStream());
                byte[] cmd = in.readNBytes(10); got.write(cmd);
                while (true) { int n = in.readInt(); if (n == 0) break; got.write(in.readNBytes(n)); }
                s.getOutputStream().write((reply + "\0").getBytes(StandardCharsets.US_ASCII)); s.getOutputStream().flush();
            } catch (Exception ignored) { }
        });
        t.start();
        return new Object[]{ss, got, t};
    }

    @Test void speaksInstreamAndReadsTheVerdict() throws Exception {
        for (String[] c : new String[][]{{"stream: OK", "CLEAN"}, {"stream: Eicar-Test-Signature FOUND", "INFECTED"}, {"INSTREAM size limit exceeded. ERROR", "ERROR"}}) {
            Object[] f = fake(c[0]); ServerSocket ss = (ServerSocket) f[0];
            byte[] data = new byte[20000]; java.util.Arrays.fill(data, (byte) 'a');
            FormScanner.Verdict v = new ClamAvScanner("127.0.0.1", ss.getLocalPort(), 5000).scan(data);
            ((Thread) f[2]).join(3000); ss.close();
            assertThat(v.name()).isEqualTo(c[1]);
            assertThat(((ByteArrayOutputStream) f[1]).size()).as("command plus every byte arrived").isEqualTo(10 + 20000);
            assertThat(new String(((ByteArrayOutputStream) f[1]).toByteArray(), 0, 10, StandardCharsets.US_ASCII)).isEqualTo("zINSTREAM\0");
        }
    }

    @Test void noHostMeansNotScanned_andAnUnreachableDaemonIsAnErrorNeverClean() {
        assertThat(new ClamAvScanner("", 3310, 1000).scan(new byte[]{1})).isEqualTo(FormScanner.Verdict.NOT_SCANNED);
        assertThat(new ClamAvScanner("127.0.0.1", 1, 1000).scan(new byte[]{1})).isEqualTo(FormScanner.Verdict.ERROR);
    }
}
