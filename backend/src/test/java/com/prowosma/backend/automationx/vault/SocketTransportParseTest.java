package com.prowosma.backend.automationx.vault;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DEV-010: the response reader used for read-only provider calls (no network). */
class SocketTransportParseTest {
    static java.io.InputStream in(String s) { return new ByteArrayInputStream(s.getBytes(StandardCharsets.ISO_8859_1)); }

    @Test void readsContentLengthChunkedAndUntilCloseBodies() throws IOException {
        var a = SocketTransport.parse(in("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 7\r\n\r\n{\"a\":1}"));
        assertThat(a.status()).isEqualTo(200); assertThat(a.body()).isEqualTo("{\"a\":1}");
        var b = SocketTransport.parse(in("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n4\r\n{\"a\"\r\n3\r\n:1}\r\n0\r\n\r\n"));
        assertThat(b.body()).isEqualTo("{\"a\":1}");
        var c = SocketTransport.parse(in("HTTP/1.1 404 Not Found\r\n\r\nmissing"));
        assertThat(c.status()).isEqualTo(404); assertThat(c.body()).isEqualTo("missing");
    }

    @Test void refusesGarbageAndOversizedAnswers() {
        assertThatThrownBy(() -> SocketTransport.parse(in("nonsense"))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> SocketTransport.parse(in("HTTP/1.1 200 OK\r\nContent-Length: " + (OutboundHttp.MAX_REPLY + 1) + "\r\n\r\nx"))).hasMessageContaining("too large");
        assertThatThrownBy(() -> SocketTransport.parse(in("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nZZ\r\n"))).hasMessageContaining("bad chunk");
        assertThatThrownBy(() -> SocketTransport.parse(in("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n" + Integer.toHexString(OutboundHttp.MAX_REPLY + 1) + "\r\nx"))).hasMessageContaining("too large");
    }
}
