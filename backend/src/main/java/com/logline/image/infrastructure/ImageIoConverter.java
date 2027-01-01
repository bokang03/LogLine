package com.logline.image.infrastructure;

import com.logline.common.rule.Rule;
import com.logline.common.rule.RuleViolation;
import com.logline.image.domain.ImageConverter;
import com.logline.image.domain.ImageLimits;
import com.logline.image.domain.ImageType;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import org.springframework.stereotype.Component;

/** JDK ImageIO와 TwelveMonkeys로 새 파일을 만든다. 원래 파일의 메타데이터는 옮기지 않는다(설계 5.1). */
@Component
class ImageIoConverter implements ImageConverter {

    private static final float JPEG_QUALITY = 0.85f;

    static {
        // 배포 파일 안의 라이브러리(WebP, JPEG)를 ImageIO가 찾게 한다.
        ImageIO.scanForPlugins();
        ImageIO.setUseCache(false);
    }

    private interface Reading<T> {
        T run(ImageReader reader) throws IOException;
    }

    @Override
    public Inspected inspect(Path file) {
        try {
            Source format = ImageHeaders.format(file);
            if (format == Source.GIF) {
                GifBlocks.Info gif = GifBlocks.rewrite(file, OutputStream.nullOutputStream());
                return new Inspected(file, format, gif.width(), gif.height());
            }
            if (format == Source.WEBP) {
                ImageHeaders.checkWebp(file);
            }
            return read(file, format, reader -> {
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw ImageHeaders.unsupported();
                }
                if (width > ImageLimits.MAX_SIDE || height > ImageLimits.MAX_SIDE
                        || (long) width * height > ImageLimits.MAX_PIXELS) {
                    throw new RuleViolation(Rule.IMAGE_TOO_LARGE);
                }
                if (format == Source.JPEG) {
                    checkScans(file, (long) width * height);
                }
                return new Inspected(file, format, width, height);
            });
        } catch (RuleViolation e) {
            throw e;
        } catch (IOException | RuntimeException broken) {
            throw ImageHeaders.unsupported();
        }
    }

    private static void checkScans(Path file, long pixels) throws IOException {
        int allowed = (int) Math.min(Integer.MAX_VALUE, ImageLimits.MAX_SCAN_PIXELS / pixels);
        int scans = ImageHeaders.jpegScans(file, Math.max(1, allowed));
        if (scans > 1 && scans > allowed) {
            throw new RuleViolation(Rule.IMAGE_TOO_LARGE);
        }
    }

    @Override
    public Converted convert(Inspected image, Path directory) throws IOException {
        Path main = directory.resolve("main");
        Path thumb = directory.resolve("thumb");
        if (image.format() == Source.GIF) {
            GifBlocks.Info gif;
            try (OutputStream out = Files.newOutputStream(main)) {
                gif = GifBlocks.rewrite(image.file(), out);
            }
            // 축소본은 첫 프레임. 프레임이 화면보다 작을 수 있어 화면 크기의 바탕에 놓는다.
            BufferedImage canvas = new BufferedImage(image.width(), image.height(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = canvas.createGraphics();
            graphics.drawImage(decode(main, Source.GIF, image.width(), image.height()), gif.left(), gif.top(), null);
            graphics.dispose();
            write(scale(canvas, ImageLimits.THUMB_SIDE, true), ImageType.GIF, thumb);
            return new Converted(ImageType.GIF, image.width(), image.height(), main, thumb);
        }

        BufferedImage decoded = decode(image.file(), image.format(), image.width(), image.height());
        ImageType type = switch (image.format()) {
            case JPEG -> ImageType.JPEG;
            case PNG -> ImageType.PNG;
            case WEBP -> transparent(decoded) ? ImageType.PNG : ImageType.JPEG;
            case GIF -> throw new IllegalStateException();
        };
        boolean alpha = type != ImageType.JPEG && decoded.getColorModel().hasAlpha();
        BufferedImage result = turn(scale(decoded, ImageLimits.OUTPUT_SIDE, alpha),
                orientation(image));
        write(result, type, main);
        write(scale(result, ImageLimits.THUMB_SIDE, alpha), type, thumb);
        return new Converted(type, result.getWidth(), result.getHeight(), main, thumb);
    }

    private static int orientation(Inspected image) {
        try {
            return ImageHeaders.orientation(image.file(), image.format());
        } catch (IOException e) {
            throw ImageHeaders.unsupported();
        }
    }

    /** 큰 이미지는 줄여 읽는다. 결과의 긴 변은 출력 크기보다 작아지지 않는다. */
    private static BufferedImage decode(Path file, Source format, int width, int height) {
        try {
            return read(file, format, reader -> {
                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, Math.max(width, height) / ImageLimits.OUTPUT_SIDE);
                param.setSourceSubsampling(step, step, 0, 0);
                // 잘린 JPEG는 예외 없이 경고만 남기므로 경고를 본다.
                boolean[] truncated = {false};
                reader.addIIOReadWarningListener((source, warning) -> truncated[0] |=
                        warning.contains("Premature") || warning.contains("Truncated"));
                BufferedImage decoded = reader.read(0, param);
                if (truncated[0]) {
                    throw ImageHeaders.unsupported();
                }
                return decoded;
            });
        } catch (RuleViolation e) {
            throw e;
        } catch (IOException | RuntimeException broken) {
            throw ImageHeaders.unsupported();
        }
    }

    private static <T> T read(Path file, Source format, Reading<T> reading) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format.name());
            if (in == null || !readers.hasNext()) {
                throw new IllegalStateException("no image reader for " + format);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                return reading.run(reader);
            } finally {
                reader.dispose();
            }
        }
    }

    private static boolean transparent(BufferedImage image) {
        if (!image.getColorModel().hasAlpha()) {
            return false;
        }
        int[] row = new int[image.getWidth()];
        for (int y = 0; y < image.getHeight(); y++) {
            image.getRGB(0, y, row.length, 1, row, 0, row.length);
            for (int pixel : row) {
                if (pixel >>> 24 != 0xFF) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 긴 변이 limit 이하인 RGB(A) 새 이미지. 색 공간도 sRGB로 바뀐다. */
    private static BufferedImage scale(BufferedImage source, int limit, boolean alpha) {
        double ratio = Math.min(1, (double) limit / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * ratio));
        int height = Math.max(1, (int) Math.round(source.getHeight() * ratio));
        BufferedImage current = source;
        // 한 번에 절반 넘게 줄이면 거칠어지므로 나눠 줄인다.
        while (current.getWidth() / 2 > width && current.getHeight() / 2 > height) {
            current = draw(current, current.getWidth() / 2, current.getHeight() / 2, alpha);
        }
        return draw(current, width, height, alpha);
    }

    private static BufferedImage draw(BufferedImage source, int width, int height, boolean alpha) {
        BufferedImage target = new BufferedImage(width, height,
                alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(source, 0, 0, width, height, null);
        graphics.dispose();
        return target;
    }

    /** EXIF의 회전 값을 적용한다. */
    private static BufferedImage turn(BufferedImage source, int orientation) {
        if (orientation == 1) {
            return source;
        }
        int w = source.getWidth();
        int h = source.getHeight();
        AffineTransform transform = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            default -> new AffineTransform(0, -1, 1, 0, 0, w);
        };
        boolean swapped = orientation >= 5;
        BufferedImage target = new BufferedImage(swapped ? h : w, swapped ? w : h, source.getType());
        Graphics2D graphics = target.createGraphics();
        graphics.drawImage(source, transform, null);
        graphics.dispose();
        return target;
    }

    private static void write(BufferedImage image, ImageType type, Path file) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName(type.name()).next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (type == ImageType.JPEG) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(JPEG_QUALITY);
            }
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }
}
