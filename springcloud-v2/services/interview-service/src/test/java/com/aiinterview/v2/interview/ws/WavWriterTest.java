package com.aiinterview.v2.interview.ws;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WavWriterTest {

    @Test
    void wrapProduces44ByteHeaderPlusPcm() {
        byte[] pcm = new byte[]{1, 2, 3, 4};
        byte[] wav = WavWriter.wrap(pcm);

        assertEquals(44 + pcm.length, wav.length);
        assertEquals("RIFF", ascii(wav, 0, 4));
        assertEquals("WAVE", ascii(wav, 8, 4));
        assertEquals("data", ascii(wav, 36, 4));
        assertEquals(pcm.length, littleEndianInt(wav, 40));
        assertEquals(36 + pcm.length, littleEndianInt(wav, 4));
        assertEquals(WavWriter.SAMPLE_RATE, littleEndianInt(wav, 24));
        assertEquals(WavWriter.SAMPLE_RATE * WavWriter.CHANNELS * WavWriter.BITS / 8,
                littleEndianInt(wav, 28));
    }

    @Test
    void writesPcmAndBackfillsHeader(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("audio/session.wav");
        byte[] first = new byte[1000];
        byte[] second = new byte[500];

        WavWriter writer = new WavWriter(file);
        writer.write(first);
        writer.write(second);
        long size = writer.finish();

        assertEquals(1500, size);
        byte[] bytes = Files.readAllBytes(file);
        assertEquals(44 + 1500, bytes.length);
        assertEquals("RIFF", ascii(bytes, 0, 4));
        assertEquals(1500, littleEndianInt(bytes, 40));
        assertEquals(WavWriter.SAMPLE_RATE, littleEndianInt(bytes, 24));
        assertEquals(1, littleEndianShort(bytes, 22));
        assertEquals(WavWriter.BITS, littleEndianShort(bytes, 34));
        assertTrue(writer.size() > 0);
    }

    private static String ascii(byte[] bytes, int offset, int length) {
        StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append((char) bytes[offset + i]);
        }
        return builder.toString();
    }

    private static int littleEndianInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff)
                | ((bytes[offset + 1] & 0xff) << 8)
                | ((bytes[offset + 2] & 0xff) << 16)
                | ((bytes[offset + 3] & 0xff) << 24);
    }

    private static int littleEndianShort(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff) | ((bytes[offset + 1] & 0xff) << 8);
    }
}
