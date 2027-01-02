package com.logline.domain.image.converter;

import com.logline.domain.image.converter.ImageConverter.Source;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 파일의 앞부분과 구획만 읽는다. 이름과 Content-Type은 믿지 않는다(설계 5.1). */
final class ImageHeaders {

    private ImageHeaders() {
    }

    static Source format(Path file) throws IOException {
        byte[] head = new byte[12];
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            if (in.length() < head.length) {
                throw unsupported();
            }
            in.readFully(head);
        }
        String text = new String(head, StandardCharsets.ISO_8859_1);
        if (text.startsWith("\u00ff\u00d8\u00ff")) {
            return Source.JPEG;
        }
        if (text.startsWith("\u0089PNG\r\n\u001a\n")) {
            return Source.PNG;
        }
        if (text.startsWith("GIF87a") || text.startsWith("GIF89a")) {
            return Source.GIF;
        }
        if (text.startsWith("RIFF") && text.startsWith("WEBP", 8)) {
            return Source.WEBP;
        }
        throw unsupported();
    }

    /**
     * JPEG의 스캔(SOS) 수. 압축된 본문 안까지 끝 표시(EOI)까지 훑는다. 해독기처럼 구획 밖의 남는 바이트는
     * 건너뛴다. stopAfter를 넘으면 더 세지 않는다.
     */
    static int jpegScans(Path file, int stopAfter) throws IOException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            int scans = 0;
            for (int value = in.read(); value >= 0; value = in.read()) {
                if (value != 0xFF) {
                    continue;
                }
                int marker = in.read();
                while (marker == 0xFF) {
                    marker = in.read();
                }
                // 본문의 FF 00, 재시작 표시, 시작 표시는 길이가 없다.
                if (marker == 0x00 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) {
                    continue;
                }
                if (marker < 0 || marker == 0xD9) {
                    break;
                }
                int length = in.read() << 8 | in.read();
                if (marker == 0xDA && ++scans > stopAfter) {
                    break;
                }
                if (length > 2) {
                    in.skipNBytes(length - 2);
                }
            }
            return scans;
        } catch (EOFException broken) {
            throw unsupported();
        }
    }

    /** 잘린 WebP와 움직이는 WebP를 거절한다. */
    static void checkWebp(Path file) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            in.seek(4);
            long end = 8 + Integer.toUnsignedLong(Integer.reverseBytes(in.readInt()));
            if (end > in.length()) {
                throw unsupported();
            }
            long at = 12;
            while (at + 8 <= end) {
                in.seek(at);
                String name = fourCharacters(in);
                long size = Integer.toUnsignedLong(Integer.reverseBytes(in.readInt()));
                if (at + 8 + size > end) {
                    throw unsupported();
                }
                boolean animated = name.equals("ANIM") || name.equals("ANMF")
                        || (name.equals("VP8X") && size >= 1 && (in.read() & 0x02) != 0);
                if (animated) {
                    throw unsupported();
                }
                at += 8 + size + (size & 1);
            }
        }
    }

    /** EXIF의 회전 값(1~8). 없거나 읽을 수 없으면 1. */
    static int orientation(Path file, Source format) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            return switch (format) {
                case JPEG -> jpegOrientation(in);
                case WEBP -> chunkOrientation(in, 12, "EXIF", false);
                case PNG -> chunkOrientation(in, 8, "eXIf", true);
                case GIF -> 1;
            };
        } catch (EOFException broken) {
            return 1;
        }
    }

    private static int jpegOrientation(RandomAccessFile in) throws IOException {
        long at = 2;
        while (at + 4 <= in.length()) {
            in.seek(at);
            if (in.readUnsignedByte() != 0xFF) {
                return 1;
            }
            int marker = in.readUnsignedByte();
            if (marker == 0xFF) {
                at++;
                continue;
            }
            // 압축된 본문이 시작되면 더 볼 것이 없다.
            if (marker == 0xDA || marker == 0xD9) {
                return 1;
            }
            int length = in.readUnsignedShort();
            if (marker == 0xE1 && length >= 8) {
                byte[] segment = new byte[length - 2];
                in.readFully(segment);
                if (new String(segment, 0, 6, StandardCharsets.ISO_8859_1).equals("Exif\0\0")) {
                    return tiffOrientation(segment, 6);
                }
            }
            at += 2 + length;
        }
        return 1;
    }

    private static int chunkOrientation(RandomAccessFile in, long start, String wanted, boolean png)
            throws IOException {
        long at = start;
        while (at + 8 <= in.length()) {
            in.seek(at);
            String name;
            long size;
            if (png) {
                size = Integer.toUnsignedLong(in.readInt());
                name = fourCharacters(in);
            } else {
                name = fourCharacters(in);
                size = Integer.toUnsignedLong(Integer.reverseBytes(in.readInt()));
            }
            if (name.equals(wanted)) {
                if (size < 8 || size > 1 << 20 || at + 8 + size > in.length()) {
                    return 1;
                }
                byte[] data = new byte[(int) size];
                in.readFully(data);
                boolean prefixed = new String(data, 0, 6, StandardCharsets.ISO_8859_1).equals("Exif\0\0");
                return tiffOrientation(data, prefixed ? 6 : 0);
            }
            at += png ? 12 + size : 8 + size + (size & 1);
        }
        return 1;
    }

    private static int tiffOrientation(byte[] data, int base) {
        try {
            boolean little = data[base] == 'I';
            int directory = base + (int) number(data, base + 4, 4, little);
            int entries = (int) number(data, directory, 2, little);
            for (int i = 0; i < entries; i++) {
                int entry = directory + 2 + i * 12;
                if (number(data, entry, 2, little) == 0x0112) {
                    int value = (int) number(data, entry + 8, 2, little);
                    return value >= 1 && value <= 8 ? value : 1;
                }
            }
            return 1;
        } catch (IndexOutOfBoundsException broken) {
            return 1;
        }
    }

    private static long number(byte[] data, int at, int length, boolean little) {
        long value = 0;
        for (int i = 0; i < length; i++) {
            value = value << 8 | (data[at + (little ? length - 1 - i : i)] & 0xFF);
        }
        return value;
    }

    private static String fourCharacters(RandomAccessFile in) throws IOException {
        byte[] name = new byte[4];
        in.readFully(name);
        return new String(name, StandardCharsets.ISO_8859_1);
    }

    static RuleViolation unsupported() {
        return new RuleViolation(Rule.IMAGE_UNSUPPORTED);
    }
}
