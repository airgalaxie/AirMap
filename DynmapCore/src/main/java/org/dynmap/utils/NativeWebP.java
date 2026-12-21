package org.dynmap.utils;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.ByteOrder;

import org.dynmap.Log;
import org.dynmap.MapType.ImageFormat;

import static java.lang.foreign.ValueLayout.*;

/** Linux libwebp simple API. Handles are shared, native image buffers are scoped to one call. */
final class NativeWebP {
    private static final int MAX_TILE = 2048; // HDMap: 128 << 4
    static final NativeWebP INSTANCE = load();

    private final MethodHandle encode, lossless, info, decode, free;

    private static NativeWebP load() {
        // The descriptors below use 64-bit size_t and little-endian ARGB (BGRA bytes).
        if (!"Linux".equals(System.getProperty("os.name")) || ADDRESS.byteSize() != 8
                || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) return null;
        try {
            NativeWebP codec = new NativeWebP();
            BufferedImage sample = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
            sample.setRGB(0, 0, 0x80123456);
            sample.setRGB(1, 0, 0xffabcdef);
            for (ImageFormat format : new ImageFormat[]{ImageFormat.FORMAT_WEBPL, ImageFormat.FORMAT_WEBP80}) {
                BufferOutputStream bytes = codec.encode(sample, format);
                BufferedImage result = codec.decode(new BufferInputStream(bytes.buf, bytes.len));
                if (result.getWidth() != 2 || result.getHeight() != 1
                        || result.getRGB(0, 0) >>> 24 != 128
                        || (format == ImageFormat.FORMAT_WEBPL && result.getRGB(0, 0) != sample.getRGB(0, 0))) {
                    throw new IOException("libwebp pixel check failed");
                }
            }
            Log.info("WebP: native libwebp.so.7 encoder and decoder ready (FFM)");
            return codec;
        } catch (IOException | RuntimeException | LinkageError e) {
            Log.warning("Native WebP unavailable, checking cwebp/dwebp: " + e);
            return null;
        }
    }

    private NativeWebP() {
        SymbolLookup lib = SymbolLookup.libraryLookup("libwebp.so.7", Arena.ofAuto());
        Linker linker = Linker.nativeLinker();
        encode = linker.downcallHandle(lib.findOrThrow("WebPEncodeBGRA"),
                FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_FLOAT, ADDRESS));
        lossless = linker.downcallHandle(lib.findOrThrow("WebPEncodeLosslessBGRA"),
                FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS));
        info = linker.downcallHandle(lib.findOrThrow("WebPGetInfo"),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, ADDRESS));
        decode = linker.downcallHandle(lib.findOrThrow("WebPDecodeBGRAInto"),
                FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_INT));
        free = linker.downcallHandle(lib.findOrThrow("WebPFree"), FunctionDescriptor.ofVoid(ADDRESS));
    }

    private static int[] argb(BufferedImage image) {
        // AirMap tiles are contiguous straight-alpha ARGB. Other rasters may need conversion.
        var raster = image.getRaster();
        if (image.getType() == BufferedImage.TYPE_INT_ARGB
                && raster.getSampleModelTranslateX() == 0 && raster.getSampleModelTranslateY() == 0
                && raster.getSampleModel() instanceof SinglePixelPackedSampleModel model
                && model.getScanlineStride() == image.getWidth()
                && raster.getDataBuffer() instanceof DataBufferInt data && data.getOffset() == 0
                && data.getData().length == image.getWidth() * image.getHeight()) {
            return data.getData();
        }
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    BufferOutputStream encode(BufferedImage image, ImageFormat format) throws IOException {
        int width = image.getWidth(), height = image.getHeight();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment pixels = arena.allocateFrom(JAVA_INT, argb(image));
            MemorySegment output = arena.allocate(ADDRESS);
            long length = format == ImageFormat.FORMAT_WEBPL
                    ? (long) lossless.invokeExact(pixels, width, height, width * 4, output)
                    : (long) encode.invokeExact(pixels, width, height, width * 4, format.getQuality(), output);
            MemorySegment data = output.get(ADDRESS, 0);
            try {
                if (length <= 0 || length > Integer.MAX_VALUE || data.address() == 0) {
                    throw new IOException("libwebp failed to encode tile");
                }
                return new BufferOutputStream(data.reinterpret(length).toArray(JAVA_BYTE));
            } finally {
                free.invokeExact(data);
            }
        } catch (Error | IOException e) {
            throw e;
        } catch (Throwable e) {
            throw new IOException("Native WebP encoding failed", e);
        }
    }

    BufferedImage decode(BufferInputStream input) throws IOException {
        long size = input.length();
        if (size <= 0 || size > input.buffer().length) throw new IOException("Invalid WebP buffer length");
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment bytes = arena.allocate(size);
            MemorySegment.copy(input.buffer(), 0, bytes, JAVA_BYTE, 0, (int) size);
            MemorySegment w = arena.allocate(JAVA_INT), h = arena.allocate(JAVA_INT);
            if ((int) info.invokeExact(bytes, size, w, h) == 0) throw new IOException("Invalid WebP header");
            int width = w.get(JAVA_INT, 0), height = h.get(JAVA_INT, 0);
            if (width <= 0 || height <= 0 || width > MAX_TILE || height > MAX_TILE) {
                throw new IOException("Invalid WebP tile dimensions: " + width + "x" + height);
            }
            MemorySegment pixels = arena.allocate((long) width * height * 4, JAVA_INT.byteAlignment());
            MemorySegment result = (MemorySegment) decode.invokeExact(bytes, size, pixels, pixels.byteSize(), width * 4);
            if (result.address() == 0) throw new IOException("Invalid WebP tile data");
            return DynmapBufferedImage.createBufferedImage(pixels.toArray(JAVA_INT), width, height);
        } catch (Error | IOException e) {
            throw e;
        } catch (Throwable e) {
            throw new IOException("Native WebP decoding failed", e);
        }
    }
}
