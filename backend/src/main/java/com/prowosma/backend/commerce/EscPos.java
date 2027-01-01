package com.prowosma.backend.commerce;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Turns the plain-text receipt into ESC/POS bytes for a thermal printer: reset, the text (ASCII only), feed and a partial cut. Not sent anywhere from here. */
public final class EscPos {
    private EscPos() {}
    public static byte[] render(String text) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[]{0x1B, 0x40});                                   // initialise
        StringBuilder clean = new StringBuilder();
        for (char ch : text.toCharArray()) clean.append(ch == '\n' || (ch >= 32 && ch < 127) ? ch : '?');   // the printer's default code page is ASCII-safe only
        o.writeBytes(clean.toString().replace("\n", "\r\n").getBytes(StandardCharsets.US_ASCII));
        o.writeBytes(new byte[]{0x1B, 0x64, 0x04});                             // feed 4 lines
        o.writeBytes(new byte[]{0x1D, 0x56, 0x42, 0x00});                       // partial cut
        return o.toByteArray();
    }
}
