package com.aiinterview.v2.interview.ws;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 边写边落盘的 WAV 写入器：先占位 44 字节头，结束时回填长度。
 */
public class WavWriter {

    public static final int SAMPLE_RATE = 16_000;
    public static final int CHANNELS = 1;
    public static final int BITS = 16;

    private final Path path;
    private final OutputStream out;
    private long dataBytes;

    public WavWriter(Path path) throws IOException {
        this.path = path;
        Files.createDirectories(path.getParent());
        this.out = new BufferedOutputStream(Files.newOutputStream(path), 64 * 1024);
        this.out.write(new byte[44]);
    }

    public Path path() {
        return path;
    }

    public synchronized long size() {
        return dataBytes;
    }

    public synchronized void write(byte[] pcm) throws IOException {
        if (pcm == null || pcm.length == 0) {
            return;
        }
        out.write(pcm);
        dataBytes += pcm.length;
    }

    public synchronized long finish() {
        try {
            out.flush();
            out.close();
        } catch (IOException ignored) {
            // 关闭失败不影响返回已有字节数
        }
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "rw")) {
            raf.seek(0);
            raf.write(header(dataBytes));
        } catch (IOException ignored) {
            // 头回填失败时文件仍是原始 PCM + 占位头，不影响主流程
        }
        return dataBytes;
    }

    /**
     * 给一段裸 PCM 加上 WAV 头，供整段转写使用。
     */
    public static byte[] wrap(byte[] pcm) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(pcm.length + 44);
        buffer.writeBytes(header(pcm.length));
        buffer.writeBytes(pcm);
        return buffer.toByteArray();
    }

    private static byte[] header(long dataBytes) {
        int byteRate = SAMPLE_RATE * CHANNELS * BITS / 8;
        byte[] header = new byte[44];
        writeAscii(header, 0, "RIFF");
        writeInt(header, 4, (int) (36 + dataBytes));
        writeAscii(header, 8, "WAVE");
        writeAscii(header, 12, "fmt ");
        writeInt(header, 16, 16);
        writeShort(header, 20, 1);
        writeShort(header, 22, CHANNELS);
        writeInt(header, 24, SAMPLE_RATE);
        writeInt(header, 28, byteRate);
        writeShort(header, 32, CHANNELS * BITS / 8);
        writeShort(header, 34, BITS);
        writeAscii(header, 36, "data");
        writeInt(header, 40, (int) dataBytes);
        return header;
    }

    private static void writeAscii(byte[] buffer, int offset, String value) {
        for (int i = 0; i < value.length(); i++) {
            buffer[offset + i] = (byte) value.charAt(i);
        }
    }

    private static void writeInt(byte[] buffer, int offset, int value) {
        buffer[offset] = (byte) (value & 0xff);
        buffer[offset + 1] = (byte) ((value >> 8) & 0xff);
        buffer[offset + 2] = (byte) ((value >> 16) & 0xff);
        buffer[offset + 3] = (byte) ((value >> 24) & 0xff);
    }

    private static void writeShort(byte[] buffer, int offset, int value) {
        buffer[offset] = (byte) (value & 0xff);
        buffer[offset + 1] = (byte) ((value >> 8) & 0xff);
    }
}
