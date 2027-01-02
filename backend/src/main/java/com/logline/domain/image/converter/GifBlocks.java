package com.logline.domain.image.converter;

import com.logline.domain.image.entity.ImageLimits;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * GIF를 블록 단위로 읽고 다시 쓴다(설계 5.1). 움직임에 필요한 것만 옮기고, 주석과 응용 확장(반복 횟수
 * 제외), 끝 표시 뒤에 붙은 내용은 버린다. 해독하지 않으므로 프레임이 많아도 메모리를 쓰지 않는다.
 */
final class GifBlocks {

    /** left, top은 첫 프레임의 위치 */
    record Info(int width, int height, int frames, int left, int top) {
    }

    private int left;
    private int top;

    private final InputStream in;
    private final OutputStream out;

    private GifBlocks(InputStream in, OutputStream out) {
        this.in = in;
        this.out = out;
    }

    /** out이 버리는 스트림이면 크기와 프레임 수만 확인한다. 잘린 파일은 거절한다. */
    static Info rewrite(Path source, OutputStream out) throws IOException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(source))) {
            return new GifBlocks(in, out).run();
        }
    }

    private Info run() throws IOException {
        out.write(bytes(6));
        byte[] screen = bytes(7);
        out.write(screen);
        int width = word(screen, 0);
        int height = word(screen, 2);
        checkSides(width, height);
        copyColorTable(screen[4] & 0xFF);

        int frames = 0;
        while (true) {
            int type = read();
            if (type == 0x3B) {
                out.write(0x3B);
                if (frames == 0) {
                    throw ImageHeaders.unsupported();
                }
                return new Info(width, height, frames, left, top);
            }
            if (type == 0x21) {
                extension();
            } else if (type == 0x2C) {
                if (++frames > ImageLimits.GIF_FRAMES
                        || (long) width * height * frames > ImageLimits.GIF_TOTAL_PIXELS) {
                    throw new RuleViolation(Rule.IMAGE_TOO_LARGE);
                }
                frame(frames == 1);
            } else {
                throw ImageHeaders.unsupported();
            }
        }
    }

    private void frame(boolean first) throws IOException {
        byte[] descriptor = bytes(9);
        if (first) {
            left = word(descriptor, 0);
            top = word(descriptor, 2);
        }
        checkSides(word(descriptor, 4), word(descriptor, 6));
        out.write(0x2C);
        out.write(descriptor);
        copyColorTable(descriptor[8] & 0xFF);
        out.write(read());
        subBlocks(out);
    }

    private void extension() throws IOException {
        int label = read();
        if (label == 0xF9) {
            // 프레임의 지연 시간과 투명색
            out.write(0x21);
            out.write(label);
            subBlocks(out);
        } else if (label == 0xFF) {
            application();
        } else {
            subBlocks(OutputStream.nullOutputStream());
        }
    }

    private void application() throws IOException {
        byte[] name = bytes(read());
        String id = new String(name, StandardCharsets.ISO_8859_1);
        boolean loops = id.equals("NETSCAPE2.0") || id.equals("ANIMEXTS1.0");
        for (int size = read(); size != 0; size = read()) {
            byte[] data = bytes(size);
            if (loops && size == 3 && data[0] == 1) {
                out.write(new byte[] {0x21, (byte) 0xFF, 11});
                out.write("NETSCAPE2.0".getBytes(StandardCharsets.ISO_8859_1));
                out.write(new byte[] {3, 1, data[1], data[2], 0});
                loops = false;
            }
        }
    }

    private void subBlocks(OutputStream to) throws IOException {
        for (int size = read(); size != 0; size = read()) {
            to.write(size);
            to.write(bytes(size));
        }
        to.write(0);
    }

    private void copyColorTable(int packed) throws IOException {
        if ((packed & 0x80) != 0) {
            out.write(bytes(3 * (2 << (packed & 7))));
        }
    }

    private static void checkSides(int width, int height) {
        if (width == 0 || height == 0) {
            throw ImageHeaders.unsupported();
        }
        if (width > ImageLimits.OUTPUT_SIDE || height > ImageLimits.OUTPUT_SIDE) {
            throw new RuleViolation(Rule.IMAGE_TOO_LARGE);
        }
    }

    private static int word(byte[] data, int at) {
        return (data[at] & 0xFF) | (data[at + 1] & 0xFF) << 8;
    }

    private int read() throws IOException {
        int value = in.read();
        if (value < 0) {
            throw ImageHeaders.unsupported();
        }
        return value;
    }

    private byte[] bytes(int count) throws IOException {
        byte[] data = in.readNBytes(count);
        if (data.length != count) {
            throw ImageHeaders.unsupported();
        }
        return data;
    }
}
