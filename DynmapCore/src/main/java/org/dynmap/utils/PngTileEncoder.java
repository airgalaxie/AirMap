package org.dynmap.utils;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.dynmap.Log;
import org.dynmap.MapType.ImageFormat;

import static java.lang.foreign.ValueLayout.*;

/** Lossless RGB/RGBA output for map tiles. Other PNG users retain their original color model. */
public final class PngTileEncoder {
    private static final int LEVEL = 6;
    private static final int MAX_TILE = 2048; // HDMap's maximum tile scale
    private static final PngTileEncoder NATIVE = load();
    private final MethodHandle allocate, bound, compress, free;

    public static BufferOutputStream encode(BufferedImage image) {
        if (NATIVE != null && image.getType() == BufferedImage.TYPE_INT_ARGB
                && image.getWidth() <= MAX_TILE && image.getHeight() <= MAX_TILE) {
            try {
                return NATIVE.encodeArgb(image);
            } catch (IOException | RuntimeException | LinkageError e) {
                Log.warning("Native PNG encoding failed, using ImageIO for this tile: " + e);
            }
        }
        return ImageIOManager.imageIOEncode(image, ImageFormat.FORMAT_PNG);
    }

    static boolean available() {
        return NATIVE != null;
    }

    private static PngTileEncoder load() {
        // The size_t parameters below are 64-bit. PNG byte order is handled explicitly.
        if (!"Linux".equals(System.getProperty("os.name")) || ADDRESS.byteSize() != 8) return null;
        try {
            PngTileEncoder codec = new PngTileEncoder();
            codec.checkPixels(new int[]{0xffaabbcc, 0xff012345});
            codec.checkPixels(new int[]{0x00123456, 0x80abcdef});
            Log.info("PNG tiles: native libdeflate.so.0 level 6 ready (FFM)");
            return codec;
        } catch (IOException | RuntimeException | LinkageError e) {
            Log.warning("Native PNG unavailable, using ImageIO: " + e);
            return null;
        }
    }

    private void checkPixels(int[] pixels) throws IOException {
        var encoded = encodeArgb(DynmapBufferedImage.createBufferedImage(pixels, 2, 1));
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(encoded.buf, 0, encoded.len))) {
            var reader = ImageIO.getImageReadersByFormatName("png").next();
            BufferedImage decoded;
            try {
                reader.setInput(stream);
                decoded = reader.read(0);
            } finally {
                reader.dispose();
            }
            if (decoded == null || !Arrays.equals(pixels, decoded.getRGB(0, 0, 2, 1, null, 0, 2))) {
                throw new IOException("PNG pixel check failed");
            }
        }
    }

    private PngTileEncoder() {
        var library = SymbolLookup.libraryLookup("libdeflate.so.0", Arena.ofAuto());
        var linker = Linker.nativeLinker();
        allocate = linker.downcallHandle(library.findOrThrow("libdeflate_alloc_compressor"),
                FunctionDescriptor.of(ADDRESS, JAVA_INT));
        bound = linker.downcallHandle(library.findOrThrow("libdeflate_zlib_compress_bound"),
                FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG));
        compress = linker.downcallHandle(library.findOrThrow("libdeflate_zlib_compress"),
                FunctionDescriptor.of(JAVA_LONG, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS, JAVA_LONG));
        free = linker.downcallHandle(library.findOrThrow("libdeflate_free_compressor"),
                FunctionDescriptor.ofVoid(ADDRESS));
    }

    private BufferOutputStream encodeArgb(BufferedImage image) throws IOException {
        int width = image.getWidth(), height = image.getHeight();
        var raster = image.getRaster();
        var model = (SinglePixelPackedSampleModel) raster.getSampleModel();
        var data = (DataBufferInt) raster.getDataBuffer();
        int[] pixels = data.getData();
        int stride = model.getScanlineStride();
        int start = data.getOffset() + model.getOffset(-raster.getSampleModelTranslateX(), -raster.getSampleModelTranslateY());
        boolean opaque = true;
        scan: for (int y = 0; y < height; y++) {
            for (int i = start + y * stride, end = i + width; i < end; i++) {
                if ((pixels[i] >>> 24) != 255) {
                    opaque = false;
                    break scan;
                }
            }
        }
        byte[] rows = new byte[height * (1 + width * (opaque ? 3 : 4))];
        int pos = 0;
        for (int y = 0; y < height; y++) {
            rows[pos++] = 0; // PNG filter None
            for (int i = start + y * stride, end = i + width; i < end; i++) {
                int pixel = pixels[i];
                rows[pos++] = (byte) (pixel >>> 16);
                rows[pos++] = (byte) (pixel >>> 8);
                rows[pos++] = (byte) pixel;
                if (!opaque) rows[pos++] = (byte) (pixel >>> 24);
            }
        }

        // A compressor cannot be used concurrently. Each call owns and releases its native state.
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment compressor = (MemorySegment) allocate.invokeExact(LEVEL);
            if (compressor.address() == 0) throw new IOException("libdeflate compressor allocation failed");
            try {
                MemorySegment input = arena.allocateFrom(JAVA_BYTE, rows);
                long capacity = (long) bound.invokeExact(compressor, input.byteSize());
                MemorySegment output = arena.allocate(capacity);
                long size = (long) compress.invokeExact(compressor, input, input.byteSize(), output, capacity);
                if (size <= 0 || size > capacity) throw new IOException("Invalid compressed PNG length");
                return png(width, height, opaque, output.asSlice(0, size));
            } finally {
                free.invokeExact(compressor);
            }
        } catch (Error | IOException e) {
            throw e;
        } catch (Throwable e) {
            throw new IOException("libdeflate call failed", e);
        }
    }

    private static BufferOutputStream png(int width, int height, boolean opaque, MemorySegment compressed) {
        // Signature + three chunk headers/trailers + thirteen bytes of IHDR data.
        int size = Math.toIntExact(compressed.byteSize());
        ByteBuffer out = ByteBuffer.allocate(8 + 3 * 12 + 13 + size);
        out.putLong(0x89504e470d0a1a0aL);
        out.putInt(13).putInt(0x49484452); // IHDR
        out.putInt(width).putInt(height).put((byte) 8).put((byte) (opaque ? 2 : 6));
        out.put((byte) 0).put((byte) 0).put((byte) 0);
        appendCrc(out, 13);
        out.putInt(size).putInt(0x49444154); // IDAT
        out.put(compressed.asByteBuffer());
        appendCrc(out, size);
        out.putInt(0).putInt(0x49454e44); // IEND
        appendCrc(out, 0);
        return new BufferOutputStream(out.array());
    }

    private static void appendCrc(ByteBuffer out, int length) {
        CRC32 crc = new CRC32();
        crc.update(out.array(), out.position() - length - 4, length + 4);
        out.putInt((int) crc.getValue());
    }
}
