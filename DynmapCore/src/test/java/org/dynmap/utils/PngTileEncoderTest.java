package org.dynmap.utils;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PngTileEncoderTest {
    private static void verify(BufferedImage image, boolean opaque) throws IOException {
        int w = image.getWidth(), h = image.getHeight();
        int[] expected = image.getRGB(0, 0, w, h, null, 0, w);
        var bytes = PngTileEncoder.encode(image);
        assertNotNull(bytes);
        ByteBuffer png = ByteBuffer.wrap(bytes.buf, 0, bytes.len);
        assertEquals(0x89504e470d0a1a0aL, png.getLong());
        if (PngTileEncoder.available() && image.getType() == BufferedImage.TYPE_INT_ARGB) {
            assertEquals(opaque ? 2 : 6, png.get(25));
        }
        while (png.hasRemaining()) {
            int length = png.getInt();
            CRC32 crc = new CRC32();
            crc.update(bytes.buf, png.position(), length + 4);
            png.position(png.position() + length + 4);
            assertEquals((int) crc.getValue(), png.getInt());
        }
        var decoded = ImageIO.read(new ByteArrayInputStream(bytes.buf, 0, bytes.len));
        assertArrayEquals(expected, decoded.getRGB(0, 0, w, h, null, 0, w));
    }

    @Test
    void opaqueAndTransparentTilesPreserveAllChannels() throws IOException {
        int[] pixels = new int[128 * 128];
        Arrays.fill(pixels, 0xff123456);
        var tile = DynmapBufferedImage.createBufferedImage(pixels, 128, 128);
        verify(tile, true);
        pixels[pixels.length - 1] = 0x80563412;
        verify(tile, false);
        pixels[0] = 0x00123456;
        verify(tile, false);
    }

    @Test
    void rgbWithoutAlphaUsesExistingImageIOPath() throws IOException {
        verify(new BufferedImage(15, 16, BufferedImage.TYPE_INT_RGB), true);
    }

    @Test
    void concurrentSubimagesRespectOffsetAndStride() throws Exception {
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = IntStream.range(0, 32).mapToObj(index -> pool.submit(() -> {
                int[] pixels = new Random(index).ints(256 * 256).toArray();
                var image = DynmapBufferedImage.createBufferedImage(pixels, 256, 256);
                verify(image.getSubimage(5, 7, 217, 129), false);
                return true;
            })).toList();
            for (var result : results) assertTrue(result.get());
        }
    }

    @Test
    void maximumTileSize() throws IOException {
        verify(new BufferedImage(2048, 2048, BufferedImage.TYPE_INT_ARGB), false);
    }
}
