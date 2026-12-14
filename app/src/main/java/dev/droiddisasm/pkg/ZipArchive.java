package dev.droiddisasm.pkg;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Minimal ZIP reader and writer tuned for APK repacking.
 *
 * <p>Reading goes through the central directory instead of a streaming
 * decompressor, so the original method, CRC, timestamps, and compressed bytes
 * survive a round trip untouched. Writing streams unchanged entries straight
 * from the source image; only replaced entries are compressed again.
 *
 * <p>Native libraries are stored without compression and padded so their data
 * starts on a 4096-byte boundary, which is what the loader expects when the
 * manifest asks for uncompressed libraries.
 */
public final class ZipArchive {

    private static final int EOCD_SIGNATURE = 0x06054b50;
    private static final int CENTRAL_SIGNATURE = 0x02014b50;
    private static final int LOCAL_SIGNATURE = 0x04034b50;
    private static final int ALIGNMENT = 4096;
    private static final int RESOURCE_ALIGNMENT = 4;
    private static final int ALIGN_FIELD = 0xD935;

    /** One central-directory record plus the source range of its payload. */
    public static final class Entry {
        public final String name;
        public final byte[] nameBytes;
        public final int versionMadeBy;
        public final int flags;
        public final int method;
        public final int dosTime;
        public final int dosDate;
        public final long crc;
        public final long compressedSize;
        public final long uncompressedSize;
        public final int externalAttributes;
        public final long localHeaderOffset;
        final int dataOffset;

        Entry(String name, byte[] nameBytes, int versionMadeBy, int flags,
              int method, int dosTime, int dosDate, long crc,
              long compressedSize, long uncompressedSize,
              int externalAttributes, long localHeaderOffset, int dataOffset) {
            this.name = name;
            this.nameBytes = nameBytes;
            this.versionMadeBy = versionMadeBy;
            this.flags = flags;
            this.method = method;
            this.dosTime = dosTime;
            this.dosDate = dosDate;
            this.crc = crc;
            this.compressedSize = compressedSize;
            this.uncompressedSize = uncompressedSize;
            this.externalAttributes = externalAttributes;
            this.localHeaderOffset = localHeaderOffset;
            this.dataOffset = dataOffset;
        }
    }

    private final byte[] source;
    private final List<Entry> entries;

    private ZipArchive(byte[] source, List<Entry> entries) {
        this.source = source;
        this.entries = entries;
    }

    public static ZipArchive read(byte[] source) throws IOException {
        int eocd = findEndRecord(source);
        int totalEntries = u16(source, eocd + 10);
        long directorySize = u32(source, eocd + 12);
        long directoryOffset = u32(source, eocd + 16);
        if (totalEntries == 0xFFFF || directorySize == 0xFFFFFFFFL
                || directoryOffset == 0xFFFFFFFFL) {
            throw new IOException("ZIP64 archives are not supported");
        }
        if (directoryOffset + directorySize > eocd) {
            throw new IOException("central directory is out of range");
        }

        List<Entry> entries = new ArrayList<>(totalEntries);
        int cursor = (int) directoryOffset;
        for (int index = 0; index < totalEntries; index++) {
            if (i32(source, cursor) != CENTRAL_SIGNATURE) {
                throw new IOException("bad central directory record");
            }
            int madeBy = u16(source, cursor + 4);
            int flags = u16(source, cursor + 8);
            int method = u16(source, cursor + 10);
            int time = u16(source, cursor + 12);
            int date = u16(source, cursor + 14);
            long crc = u32(source, cursor + 16);
            long compressed = u32(source, cursor + 20);
            long uncompressed = u32(source, cursor + 24);
            int nameLength = u16(source, cursor + 28);
            int extraLength = u16(source, cursor + 30);
            int commentLength = u16(source, cursor + 32);
            int external = i32(source, cursor + 38);
            long localOffset = u32(source, cursor + 42);
            if (compressed == 0xFFFFFFFFL || uncompressed == 0xFFFFFFFFL
                    || localOffset == 0xFFFFFFFFL) {
                throw new IOException("ZIP64 entries are not supported");
            }
            if ((flags & 0x0001) != 0) {
                throw new IOException("encrypted ZIP entries are not supported");
            }
            int nameStart = cursor + 46;
            if (nameStart + nameLength > source.length) {
                throw new IOException("bad entry name");
            }
            byte[] nameBytes = Arrays.copyOfRange(source, nameStart,
                    nameStart + nameLength);
            String name = new String(nameBytes, StandardCharsets.UTF_8);

            if (localOffset + 30 > source.length
                    || i32(source, (int) localOffset) != LOCAL_SIGNATURE) {
                throw new IOException("bad local header for " + name);
            }
            int localName = u16(source, (int) localOffset + 26);
            int localExtra = u16(source, (int) localOffset + 28);
            long dataStart = localOffset + 30 + localName + localExtra;
            if (dataStart + compressed > source.length) {
                throw new IOException("truncated entry " + name);
            }

            entries.add(new Entry(name, nameBytes, madeBy, flags, method,
                    time, date, crc, compressed, uncompressed, external,
                    localOffset, (int) dataStart));
            cursor = nameStart + nameLength + extraLength + commentLength;
        }
        return new ZipArchive(source, entries);
    }

    public List<Entry> entries() {
        return entries;
    }

    public Entry entry(String name) {
        for (Entry entry : entries) {
            if (entry.name.equals(name)) return entry;
        }
        return null;
    }

    /**
     * Rebuilds the archive to a file, replacing the named entries and skipping
     * the omitted ones. Unchanged entries keep their original compressed bytes.
     *
     * @return number of central-directory records written
     */
    public int repack(Map<String, byte[]> replacements, Set<String> omit, File target)
            throws IOException {
        try (OutputStream raw = new BufferedOutputStream(
                new FileOutputStream(target), 1 << 16)) {
            Counter out = new Counter(raw);
            List<byte[]> centralRecords = new ArrayList<>(entries.size());

            for (Entry entry : entries) {
                if (omit != null && omit.contains(entry.name)) continue;
                byte[] replacement = replacements == null
                        ? null : replacements.get(entry.name);
                boolean nativeLibrary = isNativeLibrary(entry.name);
                boolean resourcesTable = isResourcesTable(entry.name);
                if (replacement == null && resourcesTable && entry.method != 0) {
                    replacement = inflate(entry);
                }
                boolean storeAligned = nativeLibrary || resourcesTable;
                boolean aligned = storeAligned
                        && (replacement != null || entry.method == 0);
                int alignment = nativeLibrary ? ALIGNMENT : RESOURCE_ALIGNMENT;

                int method;
                long crc;
                long uncompressedSize;
                long compressedSize;

                if (replacement != null) {
                    method = aligned ? 0 : 8;
                    crc = crcOf(replacement);
                    uncompressedSize = replacement.length;
                    compressedSize = method == 0 ? replacement.length
                            : deflatedSize(replacement);
                } else if (aligned) {
                    method = 0;
                    crc = entry.crc;
                    uncompressedSize = entry.uncompressedSize;
                    compressedSize = entry.compressedSize;
                } else {
                    method = entry.method;
                    crc = entry.crc;
                    uncompressedSize = entry.uncompressedSize;
                    compressedSize = entry.compressedSize;
                }
                if (method != 0 && method != 8) {
                    throw new IOException("unsupported compression in " + entry.name);
                }

                long localOffset = out.size();
                byte[] extra = aligned
                        ? alignmentExtra(localOffset, entry.nameBytes.length, alignment)
                        : new byte[0];
                writeLocal(out, entry, method, crc, compressedSize,
                        uncompressedSize, extra);
                if (replacement != null) {
                    if (method == 0) {
                        out.write(replacement);
                    } else {
                        deflateInto(replacement, out);
                    }
                } else {
                    out.write(source, entry.dataOffset, (int) entry.compressedSize);
                }
                centralRecords.add(centralRecord(entry, method, crc,
                        compressedSize, uncompressedSize, localOffset));
            }

            long directoryOffset = out.size();
            for (byte[] record : centralRecords) out.write(record);
            long directorySize = out.size() - directoryOffset;
            writeEnd(out, centralRecords.size(), directorySize, directoryOffset);
            out.flush();
            return centralRecords.size();
        }
    }

    /** True for entries that the Android loader maps directly from the APK. */
    public static boolean isNativeLibrary(String name) {
        return name.startsWith("lib/") && name.endsWith(".so");
    }

    /** The compiled resource table must stay stored and page-safe since R. */
    public static boolean isResourcesTable(String name) {
        return "resources.arsc".equals(name);
    }

    /** Expands one stored-compressed entry into memory for a compliant rewrite. */
    private byte[] inflate(Entry entry) throws IOException {
        byte[] result = new byte[(int) entry.uncompressedSize];
        java.util.zip.Inflater inflater = new java.util.zip.Inflater(true);
        try {
            inflater.setInput(source, entry.dataOffset,
                    (int) entry.compressedSize);
            int written = 0;
            while (written < result.length) {
                int count;
                try {
                    count = inflater.inflate(result, written,
                            result.length - written);
                } catch (java.util.zip.DataFormatException bad) {
                    throw new IOException("bad compressed data in "
                            + entry.name, bad);
                }
                if (count == 0) {
                    if (inflater.finished()) break;
                    throw new IOException("truncated entry " + entry.name);
                }
                written += count;
            }
            if (written != result.length) {
                throw new IOException("bad entry size " + entry.name);
            }
            return result;
        } finally {
            inflater.end();
        }
    }

    private static void writeLocal(OutputStream out, Entry entry,
                                   int method, long crc, long compressed,
                                   long uncompressed, byte[] extra)
            throws IOException {
        int flags = entry.flags & 0x0800; // keep the UTF-8 name flag only
        byte[] header = new byte[30];
        put32(header, 0, LOCAL_SIGNATURE);
        put16(header, 4, 20);
        put16(header, 6, flags);
        put16(header, 8, method);
        put16(header, 10, entry.dosTime);
        put16(header, 12, entry.dosDate);
        put32(header, 14, crc);
        put32(header, 18, compressed);
        put32(header, 22, uncompressed);
        put16(header, 26, entry.nameBytes.length);
        put16(header, 28, extra.length);
        out.write(header);
        out.write(entry.nameBytes);
        out.write(extra);
    }

    private static byte[] centralRecord(Entry entry, int method, long crc,
                                        long compressed, long uncompressed,
                                        long localOffset) throws IOException {
        byte[] record = new byte[46 + entry.nameBytes.length];
        put32(record, 0, CENTRAL_SIGNATURE);
        put16(record, 4, entry.versionMadeBy);
        put16(record, 6, 20);
        put16(record, 8, entry.flags & 0x0800);
        put16(record, 10, method);
        put16(record, 12, entry.dosTime);
        put16(record, 14, entry.dosDate);
        put32(record, 16, crc);
        put32(record, 20, compressed);
        put32(record, 24, uncompressed);
        put16(record, 28, entry.nameBytes.length);
        put16(record, 30, 0); // extra
        put16(record, 32, 0); // comment
        put16(record, 34, 0); // disk
        put16(record, 36, 0); // internal attributes
        put32(record, 38, entry.externalAttributes);
        put32(record, 42, localOffset);
        System.arraycopy(entry.nameBytes, 0, record, 46,
                entry.nameBytes.length);
        return record;
    }

    private static void writeEnd(OutputStream out, int count,
                                 long directorySize, long directoryOffset)
            throws IOException {
        byte[] end = new byte[22];
        put32(end, 0, EOCD_SIGNATURE);
        put16(end, 4, 0);
        put16(end, 6, 0);
        put16(end, 8, count);
        put16(end, 10, count);
        put32(end, 12, directorySize);
        put32(end, 16, directoryOffset);
        put16(end, 20, 0);
        out.write(end);
    }

    /**
     * Padding field that puts the entry data on the requested boundary. The
     * field follows the usual alignment extra-field shape so other tools agree.
     */
    private static byte[] alignmentExtra(long localOffset, int nameLength,
                                         int alignment) {
        long dataStart = localOffset + 30 + nameLength;
        int padding = (int) ((alignment - (dataStart % alignment)) % alignment);
        while (padding > 0 && padding < 6) padding += alignment;
        byte[] extra = new byte[padding];
        if (padding > 0) {
            put16(extra, 0, ALIGN_FIELD);
            put16(extra, 2, padding - 4);
            put16(extra, 4, alignment);
        }
        return extra;
    }

    private static long deflatedSize(byte[] data) {
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        try {
            deflater.setInput(data);
            deflater.finish();
            long total = 0;
            byte[] chunk = new byte[1 << 16];
            while (!deflater.finished()) {
                total += deflater.deflate(chunk);
            }
            return total;
        } finally {
            deflater.end();
        }
    }

    private static void deflateInto(byte[] data, OutputStream out)
            throws IOException {
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        try {
            deflater.setInput(data);
            deflater.finish();
            byte[] chunk = new byte[1 << 16];
            while (!deflater.finished()) {
                int count = deflater.deflate(chunk);
                if (count > 0) out.write(chunk, 0, count);
            }
        } finally {
            deflater.end();
        }
    }

    private static long crcOf(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }

    private static int findEndRecord(byte[] data) throws IOException {
        if (data.length < 22) throw new IOException("file is too short for a ZIP");
        int first = Math.max(0, data.length - 22 - 0xFFFF);
        for (int at = data.length - 22; at >= first; at--) {
            if (i32(data, at) != EOCD_SIGNATURE) continue;
            int comment = u16(data, at + 20);
            if (at + 22 + comment <= data.length) return at;
        }
        throw new IOException("no ZIP end record");
    }

    private static int u16(byte[] data, int at) throws IOException {
        check(data, at, 2);
        return (data[at] & 0xff) | ((data[at + 1] & 0xff) << 8);
    }

    private static int i32(byte[] data, int at) throws IOException {
        check(data, at, 4);
        return (data[at] & 0xff) | ((data[at + 1] & 0xff) << 8)
                | ((data[at + 2] & 0xff) << 16) | ((data[at + 3] & 0xff) << 24);
    }

    private static long u32(byte[] data, int at) throws IOException {
        return i32(data, at) & 0xFFFFFFFFL;
    }

    private static void check(byte[] data, int at, int length) throws IOException {
        if (at < 0 || at + length > data.length) {
            throw new IOException("truncated archive");
        }
    }

    private static void put16(byte[] data, int at, int value) {
        data[at] = (byte) value;
        data[at + 1] = (byte) (value >>> 8);
    }

    private static void put32(byte[] data, int at, long value) {
        data[at] = (byte) value;
        data[at + 1] = (byte) (value >>> 8);
        data[at + 2] = (byte) (value >>> 16);
        data[at + 3] = (byte) (value >>> 24);
    }

    /** Output stream that tracks how many bytes have been written. */
    private static final class Counter extends OutputStream {
        private final OutputStream target;
        private long written;

        Counter(OutputStream target) {
            this.target = target;
        }

        long size() {
            return written;
        }

        @Override
        public void write(int value) throws IOException {
            target.write(value);
            written++;
        }

        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            target.write(data, offset, length);
            written += length;
        }

        @Override
        public void flush() throws IOException {
            target.flush();
        }

        @Override
        public void close() throws IOException {
            target.close();
        }
    }
}
