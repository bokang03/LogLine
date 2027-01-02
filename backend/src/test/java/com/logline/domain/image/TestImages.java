package com.logline.domain.image;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Iterator;
import java.util.Random;
import java.util.zip.CRC32;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

/** 시험에 올릴 파일을 그때 만든다. 사진이나 개인 정보가 든 파일을 저장소에 두지 않는다. */
public final class TestImages {

    /** Google이 WebP 지원 확인에 쓰는 1x1 파일 */
    public static final String WEBP_LOSSY = "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA";
    public static final String WEBP_ALPHA = "UklGRkoAAABXRUJQVlA4WAoAAAAQAAAAAAAAAAAAQUxQSAwAAAARBxAR/Q9ERP8DAABWUDggGAAA"
            + "ABQBAJ0BKgEAAQAAAP4AAA3AAP7mtQAAAA==";
    public static final String WEBP_ANIMATED = "UklGRlIAAABXRUJQVlA4WAoAAAASAAAAAAAAAAAAQU5JTQYAAAD/////AABBTk1GJgAAAAAAAAAA"
            + "AAAAAAAAAGQAAABWUDhMDQAAAC8AAAAQBxAREYiI/gcA";

    private TestImages() {
    }

    public static Path file(Path directory, byte[] content) {
        try {
            Path file = Files.createTempFile(directory, "upload", ".bin");
            Files.write(file, content);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Path webp(Path directory, String base64) {
        return file(directory, Base64.getDecoder().decode(base64));
    }

    /** 왼쪽 절반은 빨강, 오른쪽 절반은 파랑 */
    public static BufferedImage picture(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, width / 2, height);
        graphics.setColor(Color.BLUE);
        graphics.fillRect(width / 2, 0, width - width / 2, height);
        graphics.dispose();
        return image;
    }

    /** 잘 줄어들지 않는 그림. 파일이 커야 잘린 파일 시험이 본문을 자른다. */
    public static BufferedImage noise(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(1);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        return image;
    }

    public static byte[] encode(BufferedImage image, String format) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, format, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 여러 스캔으로 나눈 JPEG. JDK의 기본 구성은 색 3개에 10스캔이다. */
    public static byte[] progressive(BufferedImage image) {
        try {
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
                ImageWriteParam param = writer.getDefaultWriteParam();
                param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
                writer.setOutput(stream);
                writer.write(null, new IIOImage(image, null, null), param);
            } finally {
                writer.dispose();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static int scans(byte[] jpeg) {
        int scans = 0;
        for (int i = 0; i + 1 < jpeg.length; i++) {
            if ((jpeg[i] & 0xFF) == 0xFF && (jpeg[i + 1] & 0xFF) == 0xDA) {
                scans++;
            }
        }
        return scans;
    }

    /** 여러 스캔 JPEG의 머리에 적힌 크기만 바꾼다. 크기 확인을 큰 파일 없이 본다. */
    public static byte[] claiming(byte[] progressive, int width, int height) {
        byte[] changed = progressive.clone();
        for (int i = 0; i + 8 < changed.length; i++) {
            if ((changed[i] & 0xFF) == 0xFF && (changed[i + 1] & 0xFF) == 0xC2) {
                changed[i + 5] = (byte) (height >> 8);
                changed[i + 6] = (byte) height;
                changed[i + 7] = (byte) (width >> 8);
                changed[i + 8] = (byte) width;
                return changed;
            }
        }
        throw new IllegalArgumentException("not a progressive jpeg");
    }

    public static BufferedImage decode(byte[] content) {
        try {
            return ImageIO.read(new ByteArrayInputStream(content));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static int frames(byte[] gif) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(gif))) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
            ImageReader reader = readers.next();
            reader.setInput(in);
            return reader.getNumImages(true);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 2색 1x1 프레임을 이어 붙인 GIF. 반복 설정, 주석, 다른 응용 확장, 끝 표시 뒤의 내용을 넣을 수 있다. */
    public static byte[] gif(int width, int height, int frames, String comment, String trailing) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ascii(out, "GIF89a");
        word(out, width);
        word(out, height);
        write(out, 0x80, 0, 0, 255, 0, 0, 0, 0, 255);
        write(out, 0x21, 0xFF, 11);
        ascii(out, "NETSCAPE2.0");
        write(out, 3, 1, 0, 0, 0);
        if (comment != null) {
            write(out, 0x21, 0xFE, comment.length());
            ascii(out, comment);
            write(out, 0);
            write(out, 0x21, 0xFF, 11);
            ascii(out, "XMP DataXMP");
            write(out, comment.length());
            ascii(out, comment);
            write(out, 0);
        }
        for (int i = 0; i < frames; i++) {
            write(out, 0x21, 0xF9, 4, 0, 10, 0, 0, 0);
            write(out, 0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0);
            // LZW: 지우기, 색 0 또는 1, 끝
            write(out, 2, 2, i % 2 == 0 ? 0x44 : 0x4C, 0x01, 0);
        }
        write(out, 0x3B);
        if (trailing != null) {
            ascii(out, trailing);
        }
        return out.toByteArray();
    }

    /** IDAT이 비어 있어도 크기는 헤더에 있다. 9억 픽셀을 실제로 만들지 않는다. */
    public static byte[] pngHeader(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n');
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        ascii(header, "IHDR");
        big(header, width);
        big(header, height);
        write(header, 8, 2, 0, 0, 0);
        big(out, 13);
        byte[] chunk = header.toByteArray();
        out.writeBytes(chunk);
        CRC32 crc = new CRC32();
        crc.update(chunk);
        big(out, (int) crc.getValue());
        big(out, 0);
        ascii(out, "IDAT");
        big(out, 0x35AF061E);
        return out.toByteArray();
    }

    /** JPEG 앞에 회전 값과 위치 정보가 든 EXIF를 넣는다. */
    public static byte[] withExif(byte[] jpeg, int orientation, String location) {
        ByteArrayOutputStream tiff = new ByteArrayOutputStream();
        ascii(tiff, "MM");
        write(tiff, 0, 42);
        big(tiff, 8);
        write(tiff, 0, 2);
        // 회전(0x0112, SHORT)
        write(tiff, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation, 0, 0);
        // 위치 정보 목록(0x8825, LONG)
        write(tiff, 0x88, 0x25, 0, 4, 0, 0, 0, 1);
        big(tiff, 38);
        big(tiff, 0);
        ascii(tiff, location);
        byte[] exif = tiff.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        int length = 2 + 6 + exif.length;
        write(out, 0xFF, 0xE1, length >> 8, length & 0xFF);
        ascii(out, "Exif\0\0");
        out.writeBytes(exif);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    public static byte[] append(byte[] content, String text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(content);
        ascii(out, text);
        return out.toByteArray();
    }

    public static boolean contains(byte[] content, String text) {
        return new String(content, StandardCharsets.ISO_8859_1).contains(text);
    }

    private static void ascii(OutputStream out, String text) {
        try {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void word(ByteArrayOutputStream out, int value) {
        write(out, value & 0xFF, value >> 8);
    }

    private static void big(ByteArrayOutputStream out, int value) {
        write(out, value >>> 24, value >>> 16 & 0xFF, value >>> 8 & 0xFF, value & 0xFF);
    }

    private static void write(ByteArrayOutputStream out, int... values) {
        for (int value : values) {
            out.write(value);
        }
    }
}
