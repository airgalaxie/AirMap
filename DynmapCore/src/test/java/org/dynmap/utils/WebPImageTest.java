package org.dynmap.utils;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.dynmap.MapType.ImageEncoding;
import org.dynmap.MapType.ImageFormat;
import org.dynmap.storage.MapStorageTile.TileRead;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class WebPImageTest {
    private static TileRead tile(BufferOutputStream bytes, ImageEncoding format) {
        TileRead tile = new TileRead();
        tile.format = format;
        tile.image = new BufferInputStream(bytes.buf, bytes.len);
        return tile;
    }

    @Test
    void allNativeWebPFormatsPreserveAlphaAndLosslessColors() throws IOException {
        assumeTrue(ImageIOManager.hasNativeWebP(), "Linux libwebp unavailable");
        int[] pixels = new int[128 * 128];
        for (int i = 0; i < pixels.length; i++) pixels[i] = (i << 24) | 0x008135ef;
        BufferedImage image = DynmapBufferedImage.createBufferedImage(pixels, 128, 128);
        for (ImageFormat fmt : ImageFormat.values()) {
            if (fmt.getEncoding() != ImageEncoding.WEBP) continue;
            BufferOutputStream bytes = ImageIOManager.imageIOEncode(image, fmt);
            assertNotNull(bytes);
            assertEquals("RIFF", new String(bytes.buf, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
            assertEquals("WEBP", new String(bytes.buf, 8, 4, java.nio.charset.StandardCharsets.US_ASCII));
            BufferedImage decoded = ImageIOManager.imageIODecode(tile(bytes, ImageEncoding.WEBP));
            assertEquals(128, decoded.getWidth());
            assertEquals(128, decoded.getHeight());
            for (int i = 0; i < pixels.length; i++) {
                int actual = decoded.getRGB(i % 128, i / 128);
                assertEquals(pixels[i] >>> 24, actual >>> 24);
                if (fmt == ImageFormat.FORMAT_WEBPL && pixels[i] >>> 24 != 0) assertEquals(pixels[i], actual);
            }
            assertEquals(0x81, (decoded.getRGB(127, 127) >> 16) & 255, 4);
        }
    }

    @Test
    void nativeDecoderHonorsLogicalLengthAndRejectsBadData() {
        assumeTrue(ImageIOManager.hasNativeWebP());
        BufferOutputStream bytes = ImageIOManager.imageIOEncode(
                new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB), ImageFormat.FORMAT_WEBPL);
        bytes.len = 8;
        assertThrows(IOException.class, () -> ImageIOManager.imageIODecode(tile(bytes, ImageEncoding.WEBP)));
        bytes.len = bytes.buf.length + 1;
        assertThrows(IOException.class, () -> ImageIOManager.imageIODecode(tile(bytes, ImageEncoding.WEBP)));
    }

    @Test
    void concurrentSubimagesUseIndependentBuffers() throws Exception {
        assumeTrue(ImageIOManager.hasNativeWebP());
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = IntStream.range(0, 32).mapToObj(index -> pool.submit(() -> {
                BufferedImage part = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB).getSubimage(8, 9, 32, 16);
                part.setRGB(1, 2, 0xff776600 | index);
                var encoded = ImageIOManager.imageIOEncode(part, ImageFormat.FORMAT_WEBPL);
                var decoded = ImageIOManager.imageIODecode(tile(encoded, ImageEncoding.WEBP));
                assertEquals(0xff776600 | index, decoded.getRGB(1, 2));
                return true;
            })).toList();
            for (var result : results) assertTrue(result.get());
        }
    }

    @Test
    void pngAndJpegRemainReadable() throws IOException {
        int[] pixels = new int[128 * 128];
        Arrays.fill(pixels, 0xff885533);
        var image = DynmapBufferedImage.createBufferedImage(pixels, 128, 128);
        for (ImageFormat fmt : ImageFormat.values()) {
            if (fmt.getEncoding() == ImageEncoding.WEBP) continue;
            var bytes = ImageIOManager.imageIOEncode(image, fmt);
            assertNotNull(bytes);
            var decoded = ImageIOManager.imageIODecode(tile(bytes, fmt.getEncoding()));
            assertEquals(128, decoded.getWidth());
            assertEquals(fmt == ImageFormat.FORMAT_PNG, decoded.getColorModel().hasAlpha());
        }
    }
}
