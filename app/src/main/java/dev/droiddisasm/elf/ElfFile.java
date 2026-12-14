package dev.droiddisasm.elf;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Read-only ELF parser for 32-bit and 64-bit images, either byte order.
 *
 * <p>The parser keeps the original byte array; callers can read section
 * contents or translate virtual addresses through {@link #readVirtual(long, int)}.
 */
public final class ElfFile {

    public static final int EM_ARM = 40;
    public static final int EM_AARCH64 = 183;

    public static final int ET_REL = 1;
    public static final int ET_EXEC = 2;
    public static final int ET_DYN = 3;
    public static final int ET_CORE = 4;

    private static final int SHN_XINDEX = 0xffff;

    private final byte[] data;
    private final ByteBuffer buffer;

    public final boolean is64;
    public final boolean littleEndian;
    public final int type;
    public final int machine;
    public final long flags;
    public final long entry;

    private final List<ElfSection> sections;
    private final List<ElfSegment> segments;
    private final List<ElfSymbol> symbols;
    private final List<ElfRelocation> relocations;

    private ElfFile(byte[] data, boolean is64, boolean littleEndian, int type, int machine,
                    long flags, long entry, List<ElfSection> sections,
                    List<ElfSegment> segments, List<ElfSymbol> symbols,
                    List<ElfRelocation> relocations) {
        this.data = data;
        this.buffer = ByteBuffer.wrap(data).order(
                littleEndian ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        this.is64 = is64;
        this.littleEndian = littleEndian;
        this.type = type;
        this.machine = machine;
        this.flags = flags;
        this.entry = entry;
        this.sections = Collections.unmodifiableList(sections);
        this.segments = Collections.unmodifiableList(segments);
        this.symbols = Collections.unmodifiableList(symbols);
        this.relocations = Collections.unmodifiableList(relocations);
    }

    private static byte[] sliceBytes(byte[] source, long offset, long length) {
        if (offset < 0 || offset >= source.length || length <= 0) return new byte[0];
        int start = (int) offset;
        int count = (int) Math.min(length, source.length - offset);
        byte[] result = new byte[count];
        System.arraycopy(source, start, result, 0, count);
        return result;
    }

    public static boolean looksLikeElf(byte[] data) {
        return data != null && data.length >= 16
                && data[0] == 0x7f && data[1] == 'E' && data[2] == 'L' && data[3] == 'F';
    }

    public static ElfFile parse(byte[] data) throws ElfException {
        if (!looksLikeElf(data)) {
            throw new ElfException("Not an ELF file.");
        }

        int elfClass = data[4] & 0xff;
        if (elfClass != 1 && elfClass != 2) {
            throw new ElfException("Unknown ELF class " + elfClass + ".");
        }
        boolean is64 = elfClass == 2;

        int encoding = data[5] & 0xff;
        if (encoding != 1 && encoding != 2) {
            throw new ElfException("Unknown ELF data encoding " + encoding + ".");
        }
        boolean littleEndian = encoding == 1;

        ByteBuffer buf = ByteBuffer.wrap(data).order(
                littleEndian ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);

        long headerSize = is64 ? 64 : 52;
        if (data.length < headerSize) {
            throw new ElfException("Truncated ELF header.");
        }

        int type = u16(buf, 16);
        int machine = u16(buf, 18);
        long version = u32(buf, 20);
        if (version != 1) {
            throw new ElfException("Unsupported ELF version " + version + ".");
        }

        long entry;
        long programOffset;
        long sectionOffset;
        long elfFlags;
        int programEntrySize;
        int programCount;
        int sectionEntrySize;
        int sectionCount;
        int stringTableIndex;

        if (is64) {
            entry = u64(buf, 24);
            programOffset = u64(buf, 32);
            sectionOffset = u64(buf, 40);
            elfFlags = u32(buf, 48);
            programEntrySize = u16(buf, 54);
            programCount = u16(buf, 56);
            sectionEntrySize = u16(buf, 58);
            sectionCount = u16(buf, 60);
            stringTableIndex = u16(buf, 62);
        } else {
            entry = u32(buf, 24);
            programOffset = u32(buf, 28);
            sectionOffset = u32(buf, 32);
            elfFlags = u32(buf, 36);
            programEntrySize = u16(buf, 42);
            programCount = u16(buf, 44);
            sectionEntrySize = u16(buf, 46);
            sectionCount = u16(buf, 48);
            stringTableIndex = u16(buf, 50);
        }

        int minimumSectionSize = is64 ? 64 : 40;
        if (sectionOffset > 0 && sectionEntrySize < minimumSectionSize) {
            throw new ElfException("Invalid section header size " + sectionEntrySize + ".");
        }
        if (programOffset > 0 && programEntrySize < (is64 ? 56 : 32)) {
            throw new ElfException("Invalid program header size " + programEntrySize + ".");
        }

        // Extended section numbering: section 0 carries the real count and
        // the string table index when the 16-bit fields overflow.
        if (sectionOffset > 0 && sectionCount == 0 && sectionEntrySize > 0) {
            if (sectionOffset + sectionEntrySize > data.length) {
                throw new ElfException("Section table past end of file.");
            }
            sectionCount = (int) u32(buf, (int) sectionOffset + (is64 ? 32 : 20));
        }
        if (stringTableIndex == SHN_XINDEX && sectionOffset > 0 && sectionEntrySize > 0) {
            stringTableIndex = (int) u32(buf, (int) sectionOffset + (is64 ? 40 : 24));
        }

        List<ElfSection> sections = new ArrayList<>();

        if (sectionOffset > 0 && sectionCount > 0) {
            if (sectionOffset + (long) sectionCount * sectionEntrySize > data.length) {
                throw new ElfException("Section table past end of file.");
            }
            for (int i = 0; i < sectionCount; i++) {
                int base = (int) (sectionOffset + (long) i * sectionEntrySize);
                int nameIndex;
                int sectionType;
                long sectionFlags;
                long address;
                long offset;
                long size;
                int link;
                int info;
                long alignment;
                long entrySize;

                if (is64) {
                    nameIndex = u32(buf, base);
                    sectionType = u32(buf, base + 4);
                    sectionFlags = u64(buf, base + 8);
                    address = u64(buf, base + 16);
                    offset = u64(buf, base + 24);
                    size = u64(buf, base + 32);
                    link = u32(buf, base + 40);
                    info = u32(buf, base + 44);
                    alignment = u64(buf, base + 48);
                    entrySize = u64(buf, base + 56);
                } else {
                    nameIndex = u32(buf, base);
                    sectionType = u32(buf, base + 4);
                    sectionFlags = u32(buf, base + 8);
                    address = u32(buf, base + 12);
                    offset = u32(buf, base + 16);
                    size = u32(buf, base + 20);
                    link = u32(buf, base + 24);
                    info = u32(buf, base + 28);
                    alignment = u32(buf, base + 32);
                    entrySize = u32(buf, base + 36);
                }

                sections.add(new ElfSection(i, "", sectionType, sectionFlags, address,
                        offset, size, link, info, alignment, entrySize));
            }

            if (stringTableIndex >= 0 && stringTableIndex < sections.size()) {
                ElfSection stringTable = sections.get(stringTableIndex);
                byte[] table = sliceBytes(data, stringTable.offset, stringTable.size);
                List<ElfSection> named = new ArrayList<>(sections.size());
                for (ElfSection section : sections) {
                    int base = (int) (sectionOffset + (long) section.index * sectionEntrySize);
                    int nameOffset = u32(buf, base);
                    String name = stringAt(table, nameOffset);
                    named.add(new ElfSection(section.index, name, section.type, section.flags,
                            section.address, section.offset, section.size, section.link,
                            section.info, section.addressAlign, section.entrySize));
                }
                sections = named;
            }
        }

        List<ElfSegment> segments = new ArrayList<>();
        if (programOffset > 0 && programCount > 0) {
            if (programOffset + (long) programCount * programEntrySize > data.length) {
                throw new ElfException("Program table past end of file.");
            }
            for (int i = 0; i < programCount; i++) {
                int base = (int) (programOffset + (long) i * programEntrySize);
                int segmentType;
                int segmentFlags;
                long offset;
                long virtualAddress;
                long physicalAddress;
                long fileSize;
                long memorySize;
                long alignment;

                if (is64) {
                    segmentType = u32(buf, base);
                    segmentFlags = u32(buf, base + 4);
                    offset = u64(buf, base + 8);
                    virtualAddress = u64(buf, base + 16);
                    physicalAddress = u64(buf, base + 24);
                    fileSize = u64(buf, base + 32);
                    memorySize = u64(buf, base + 40);
                    alignment = u64(buf, base + 48);
                } else {
                    segmentType = u32(buf, base);
                    offset = u32(buf, base + 4);
                    virtualAddress = u32(buf, base + 8);
                    physicalAddress = u32(buf, base + 12);
                    fileSize = u32(buf, base + 16);
                    memorySize = u32(buf, base + 20);
                    segmentFlags = u32(buf, base + 24);
                    alignment = u32(buf, base + 28);
                }

                segments.add(new ElfSegment(i, segmentType, segmentFlags, offset,
                        virtualAddress, physicalAddress, fileSize, memorySize, alignment));
            }
        }

        List<ElfSymbol> symbols = new ArrayList<>();
        for (ElfSection section : sections) {
            if (section.type != ElfSection.TYPE_SYMTAB
                    && section.type != ElfSection.TYPE_DYNSYM) {
                continue;
            }
            boolean dynamic = section.type == ElfSection.TYPE_DYNSYM;
            long entrySize = section.entrySize;
            if (entrySize <= 0) entrySize = is64 ? 24 : 16;
            int count = (int) (section.size / entrySize);
            if (section.offset + section.size > data.length) count = 0;

            byte[] strings = new byte[0];
            if (section.link >= 0 && section.link < sections.size()) {
                ElfSection stringTable = sections.get(section.link);
                strings = sliceBytes(data, stringTable.offset, stringTable.size);
            }

            for (int i = 0; i < count; i++) {
                int base = (int) (section.offset + i * entrySize);
                int nameIndex;
                long value;
                long size;
                int info;
                int other;
                int sectionIndex;

                if (is64) {
                    nameIndex = u32(buf, base);
                    info = data[base + 4] & 0xff;
                    other = data[base + 5] & 0xff;
                    sectionIndex = u16(buf, base + 6);
                    value = u64(buf, base + 8);
                    size = u64(buf, base + 16);
                } else {
                    nameIndex = u32(buf, base);
                    value = u32(buf, base + 4);
                    size = u32(buf, base + 8);
                    info = data[base + 12] & 0xff;
                    other = data[base + 13] & 0xff;
                    sectionIndex = u16(buf, base + 14);
                }

                int binding = info >> 4;
                int symbolType = info & 0x0f;
                String name = stringAt(strings, nameIndex);
                boolean thumb = machine == EM_ARM && (value & 1) != 0;
                symbols.add(new ElfSymbol(name, value, size, binding, symbolType,
                        other & 0x03, sectionIndex, thumb, dynamic));
            }
        }

        List<ElfRelocation> relocations = parseRelocations(sections, buf, data, is64);

        return new ElfFile(data, is64, littleEndian, type, machine, elfFlags, entry,
                sections, segments, symbols, relocations);
    }

    /** Reads .rel/.rela and .rel.dyn/.rela.dyn entries into one ordered list. */
    private static List<ElfRelocation> parseRelocations(List<ElfSection> sections,
                                                         ByteBuffer buf, byte[] data,
                                                         boolean is64) {
        List<ElfRelocation> result = new ArrayList<>();
        java.util.Map<Integer, String[]> symbolNames = new java.util.HashMap<>();

        for (ElfSection section : sections) {
            boolean rela = section.type == ElfSection.TYPE_RELA;
            if (!rela && section.type != ElfSection.TYPE_REL) continue;
            long entrySize = section.entrySize;
            if (entrySize <= 0) {
                entrySize = is64 ? (rela ? 24 : 16) : (rela ? 12 : 8);
            }
            if (section.offset < 0 || section.offset >= data.length) continue;
            int count = (int) Math.min(Integer.MAX_VALUE, section.size / entrySize);
            if (section.offset + (long) count * entrySize > data.length) {
                count = (int) Math.max(0, (data.length - section.offset) / entrySize);
            }

            String[] names = symbolNames.get(section.link);
            if (names == null) {
                names = readSymbolNames(sections, buf, data, is64, section.link);
                symbolNames.put(section.link, names);
            }

            String target = "";
            if (section.info >= 0 && section.info < sections.size()) {
                target = sections.get(section.info).name;
            }

            for (int i = 0; i < count; i++) {
                int base = (int) (section.offset + i * entrySize);
                long address;
                long info;
                long addend = 0;
                if (is64) {
                    address = u64(buf, base);
                    info = u64(buf, base + 8);
                    if (rela) addend = buf.getLong(base + 16);
                } else {
                    address = u32(buf, base) & 0xffffffffL;
                    info = u32(buf, base + 4) & 0xffffffffL;
                    if (rela) addend = buf.getInt(base + 8);
                }
                int symbolIndex;
                int type;
                if (is64) {
                    symbolIndex = (int) (info >>> 32);
                    type = (int) (info & 0xffffffffL);
                } else {
                    symbolIndex = (int) ((info >>> 8) & 0xffffff);
                    type = (int) (info & 0xff);
                }
                String symbol = symbolIndex >= 0 && symbolIndex < names.length
                        && names[symbolIndex] != null ? names[symbolIndex] : "";
                boolean dynamic = section.name.contains("dyn");
                result.add(new ElfRelocation(address, type, addend, symbol,
                        target, rela, dynamic));
            }
        }
        return result;
    }

    private static String[] readSymbolNames(List<ElfSection> sections, ByteBuffer buf,
                                            byte[] data, boolean is64, int symtabIndex) {
        if (symtabIndex < 0 || symtabIndex >= sections.size()) return new String[0];
        ElfSection symtab = sections.get(symtabIndex);
        if (symtab.type != ElfSection.TYPE_SYMTAB
                && symtab.type != ElfSection.TYPE_DYNSYM) {
            return new String[0];
        }
        long entrySize = symtab.entrySize > 0 ? symtab.entrySize : (is64 ? 24 : 16);
        int count = (int) Math.min(Integer.MAX_VALUE, symtab.size / entrySize);
        if (symtab.offset + (long) count * entrySize > data.length) {
            count = (int) Math.max(0, (data.length - symtab.offset) / entrySize);
        }
        byte[] strings = new byte[0];
        if (symtab.link >= 0 && symtab.link < sections.size()) {
            ElfSection table = sections.get(symtab.link);
            if (table.offset >= 0 && table.offset < data.length) {
                int start = (int) table.offset;
                int length = (int) Math.min(table.size, data.length - table.offset);
                strings = new byte[length];
                System.arraycopy(data, start, strings, 0, length);
            }
        }
        String[] names = new String[count];
        for (int i = 0; i < count; i++) {
            int base = (int) (symtab.offset + i * entrySize);
            int nameIndex = u32(buf, base);
            names[i] = stringAt(strings, nameIndex);
        }
        return names;
    }

    public List<ElfSection> sections() {
        return sections;
    }

    public List<ElfSegment> segments() {
        return segments;
    }

    public List<ElfSymbol> symbols() {
        return symbols;
    }

    public List<ElfRelocation> relocations() {
        return relocations;
    }

    public byte[] data() {
        return data;
    }

    public int size() {
        return data.length;
    }

    public String machineName() {
        switch (machine) {
            case EM_ARM:
                return "ARM";
            case EM_AARCH64:
                return "AArch64";
            case 3:
                return "x86";
            case 62:
                return "x86-64";
            default:
                return "machine " + machine;
        }
    }

    public String typeName() {
        switch (type) {
            case ET_REL:
                return "relocatable";
            case ET_EXEC:
                return "executable";
            case ET_DYN:
                return "shared object";
            case ET_CORE:
                return "core";
            default:
                return "type " + type;
        }
    }

    public ElfSection findSection(String name) {
        for (ElfSection section : sections) {
            if (section.name.equals(name)) return section;
        }
        return null;
    }

    public ElfSection sectionContaining(long address) {
        for (ElfSection section : sections) {
            if (!section.isAllocated()) continue;
            if (section.isNoBits()) continue;
            if (section.containsAddress(address)) return section;
        }
        return null;
    }

    public ElfSegment segmentContaining(long address) {
        for (ElfSegment segment : segments) {
            if (segment.containsAddress(address)) return segment;
        }
        return null;
    }

    public byte[] sectionBytes(ElfSection section) {
        if (section.isNoBits()) {
            return new byte[(int) Math.min(section.size, Integer.MAX_VALUE)];
        }
        return slice(section.offset, section.size);
    }

    /** Translate a virtual address to a file offset, or -1. */
    public long virtualToFile(long address) {
        for (ElfSection section : sections) {
            if (!section.isAllocated() || section.isNoBits()) continue;
            if (section.containsAddress(address)) {
                return section.offset + (address - section.address);
            }
        }
        for (ElfSegment segment : segments) {
            if (!segment.isLoad() || segment.fileSize == 0) continue;
            if (address >= segment.virtualAddress
                    && address < segment.virtualAddress + segment.fileSize) {
                return segment.offset + (address - segment.virtualAddress);
            }
        }
        return -1;
    }

    /** Translate a file offset to a virtual address, or -1. */
    public long fileToVirtual(long offset) {
        for (ElfSection section : sections) {
            if (!section.isAllocated() || section.isNoBits()) continue;
            if (offset >= section.offset && offset < section.offset + section.size) {
                return section.address + (offset - section.offset);
            }
        }
        for (ElfSegment segment : segments) {
            if (!segment.isLoad() || segment.fileSize == 0) continue;
            if (offset >= segment.offset && offset < segment.offset + segment.fileSize) {
                return segment.virtualAddress + (offset - segment.offset);
            }
        }
        return -1;
    }

    /** Read bytes at a virtual address. Missing tails are zero-filled. */
    public byte[] readVirtual(long address, int length) {
        byte[] result = new byte[length];
        long offset = virtualToFile(address);
        if (offset < 0 || offset >= data.length) return result;
        int available = (int) Math.min(length, data.length - offset);
        System.arraycopy(data, (int) offset, result, 0, available);
        return result;
    }

    /** Little-endian 32-bit read at a virtual address, or 0 when unmapped. */
    public int readIntVirtual(long address) {
        byte[] bytes = readVirtual(address, 4);
        if (littleEndian) {
            return (bytes[0] & 0xff) | (bytes[1] & 0xff) << 8
                    | (bytes[2] & 0xff) << 16 | (bytes[3] & 0xff) << 24;
        }
        return (bytes[3] & 0xff) | (bytes[2] & 0xff) << 8
                | (bytes[1] & 0xff) << 16 | (bytes[0] & 0xff) << 24;
    }

    public byte[] slice(long offset, long length) {
        if (offset < 0 || offset >= data.length || length <= 0) return new byte[0];
        int start = (int) offset;
        int count = (int) Math.min(length, data.length - offset);
        byte[] result = new byte[count];
        System.arraycopy(data, start, result, 0, count);
        return result;
    }

    public String stringAt(long offset) {
        return stringAt(data, (int) offset);
    }

    private static String stringAt(byte[] table, int offset) {
        if (table.length == 0 || offset < 0 || offset >= table.length) return "";
        int end = offset;
        while (end < table.length && table[end] != 0) end++;
        return new String(table, offset, end - offset, StandardCharsets.UTF_8);
    }

    private static int u16(ByteBuffer buffer, int offset) {
        return buffer.getShort(offset) & 0xffff;
    }

    private static int u32(ByteBuffer buffer, int offset) {
        return buffer.getInt(offset);
    }

    private static long u64(ByteBuffer buffer, int offset) {
        return buffer.getLong(offset);
    }
}
