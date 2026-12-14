package dev.droiddisasm.analysis;

import dev.droiddisasm.elf.ElfException;
import dev.droiddisasm.elf.ElfFile;
import dev.droiddisasm.elf.ElfRelocation;
import dev.droiddisasm.elf.ElfSection;
import dev.droiddisasm.elf.ElfSymbol;
import dev.droiddisasm.il2cpp.Metadata;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** A loaded shared object with everything the browser windows need. */
public final class Library {

    private static final int MAX_STRINGS = 200_000;
    private static final int MIN_STRING = 4;

    private final String displayName;
    private final String path;
    private final byte[] originalBytes;
    private final ElfFile elf;
    private final Disassembler disassembler;

    private final List<Function> functions;
    private final TreeMap<Long, Function> functionByStart = new TreeMap<>();
    private final List<ElfSymbol> imports;
    private final List<ElfRelocation> relocations;
    private final List<StringItem> strings;

    private final Map<Long, String> userNames = new HashMap<>();
    private final Map<Long, String> comments = new HashMap<>();
    private final Map<Long, Patch> patches = new java.util.LinkedHashMap<>();
    private Metadata metadata;

    public Library(String displayName, String path, byte[] data) throws ElfException {
        this.displayName = displayName;
        this.path = path;
        this.originalBytes = data;
        this.elf = ElfFile.parse(data);
        this.disassembler = new Disassembler(elf);
        this.functions = buildFunctions();
        for (Function function : functions) functionByStart.put(function.start, function);
        this.imports = buildImports();
        this.relocations = buildRelocations();
        this.strings = buildStrings();
    }

    public String displayName() {
        return displayName;
    }

    public String path() {
        return path;
    }

    public byte[] originalBytes() {
        return originalBytes;
    }

    public ElfFile elf() {
        return elf;
    }

    public Disassembler disassembler() {
        return disassembler;
    }

    public List<Function> functions() {
        return functions;
    }

    public List<ElfSymbol> imports() {
        return imports;
    }

    public List<ElfRelocation> relocations() {
        return relocations;
    }

    public List<StringItem> strings() {
        return strings;
    }

    public Metadata metadata() {
        return metadata;
    }

    public void setMetadata(Metadata value) {
        metadata = value;
    }

    public boolean isArm64() {
        return elf.machine == ElfFile.EM_AARCH64;
    }

    public String architecture() {
        return elf.machineName();
    }

    /** Entry point with the ARM Thumb bit cleared. */
    public long entryAddress() {
        return elf.entry & ~1L;
    }

    public Function functionAt(long address) {
        Map.Entry<Long, Function> entry = functionByStart.floorEntry(address);
        if (entry == null) return null;
        Function function = entry.getValue();
        if (address >= function.start && address < function.end) return function;
        return null;
    }

    public Function functionStartingAt(long address) {
        return functionByStart.get(address);
    }

    public String nameOf(Function function) {
        String renamed = userNames.get(function.start);
        if (renamed != null && !renamed.isEmpty()) return renamed;
        return function.displayName();
    }

    public String nameAt(long address) {
        Function function = functionStartingAt(address);
        if (function != null) return nameOf(function);
        return "sub_" + Long.toHexString(address);
    }

    public void rename(long address, String name) {
        if (name == null || name.trim().isEmpty()) {
            userNames.remove(address);
        } else {
            userNames.put(address, name.trim());
        }
    }

    public Map<Long, String> userNames() {
        return userNames;
    }

    public void setComment(long address, String text) {
        if (text == null || text.trim().isEmpty()) {
            comments.remove(address);
        } else {
            comments.put(address, text);
        }
    }

    public String commentAt(long address) {
        return comments.get(address);
    }

    public Map<Long, String> comments() {
        return comments;
    }

    /** A byte edit kept in the working image; before[] restores it. */
    public static final class Patch {
        public final long address;
        public final byte[] before;
        public final byte[] after;
        public final String label;

        Patch(long address, byte[] before, byte[] after, String label) {
            this.address = address;
            this.before = before;
            this.after = after;
            this.label = label;
        }
    }

    public Map<Long, Patch> patches() {
        return patches;
    }

    public boolean hasPatch(long address) {
        return patches.containsKey(address);
    }

    /** Writes bytes at a virtual address. Returns null when out of range. */
    public Patch patch(long address, byte[] bytes, String label) {
        if (bytes == null || bytes.length == 0) return null;
        long file = elf.virtualToFile(address);
        if (file < 0 || file + bytes.length > originalBytes.length) return null;
        int start = (int) file;
        Patch previous = patches.get(address);
        byte[] before = previous != null && previous.before.length == bytes.length
                ? previous.before
                : java.util.Arrays.copyOfRange(originalBytes, start, start + bytes.length);
        byte[] after = bytes.clone();
        System.arraycopy(after, 0, originalBytes, start, after.length);
        Patch record = new Patch(address, before, after, label);
        patches.put(address, record);
        return record;
    }

    /** Restores a recorded patch from persisted before/after bytes. */
    public boolean restorePatch(long address, byte[] before, byte[] after, String label) {
        if (after == null || after.length == 0) return false;
        long file = elf.virtualToFile(address);
        if (file < 0 || file + after.length > originalBytes.length) return false;
        System.arraycopy(after, 0, originalBytes, (int) file, after.length);
        patches.put(address, new Patch(address,
                before == null ? after.clone() : before,
                after.clone(), label == null ? "Patch" : label));
        return true;
    }

    /** Restores the bytes a patch replaced. */
    public boolean revertPatch(long address) {
        Patch record = patches.remove(address);
        if (record == null) return false;
        long file = elf.virtualToFile(address);
        if (file < 0 || file + record.before.length > originalBytes.length) return false;
        System.arraycopy(record.before, 0, originalBytes, (int) file, record.before.length);
        return true;
    }

    public boolean isExecutableAddress(long address) {
        ElfSection section = elf.sectionContaining(address);
        if (section != null) return section.isExecutable();
        dev.droiddisasm.elf.ElfSegment segment = elf.segmentContaining(address);
        return segment != null && segment.isExecutable();
    }

    // ---------------------------------------------------------------------

    private List<Function> buildFunctions() {
        Map<Long, Function> found = new TreeMap<>();
        Set<Long> namedStarts = new HashSet<>();

        for (ElfSymbol symbol : elf.symbols()) {
            if (!symbol.isFunction()) continue;
            if (symbol.isUndefined()) continue;
            if (symbol.name.isEmpty()) continue;
            long address = symbol.address();
            if (address == 0 || !isExecutableAddress(address)) continue;

            boolean exported = symbol.binding != ElfSymbol.BIND_LOCAL;
            Function existing = found.get(address);
            Function candidate = new Function(symbol.name, address,
                    address + Math.max(0, symbol.size), symbol.thumb, exported, false);
            if (existing == null || existing.synthetic) {
                found.put(address, candidate);
                namedStarts.add(address);
            }
        }

        // Stripped images still have recognisable prologues. Scan every
        // executable section for the common frame setup sequences.
        for (ElfSection section : elf.sections()) {
            if (!section.isExecutable() || section.size == 0) continue;
            scanPrologues(section, found, namedStarts);
        }

        // The entry point is a function even without a symbol.
        if (elf.machine == ElfFile.EM_AARCH64 || elf.machine == ElfFile.EM_ARM) {
            long entry = elf.entry & ~1L;
            if (entry != 0 && isExecutableAddress(entry) && !found.containsKey(entry)) {
                found.put(entry, new Function("entry", entry, entry, false, false, true));
            }
        }

        List<Function> ordered = new ArrayList<>(found.values());
        Collections.sort(ordered, (a, b) -> Long.compare(a.start, b.start));

        List<Function> sized = new ArrayList<>(ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            Function function = ordered.get(i);
            long end = function.end;
            ElfSection section = elf.sectionContaining(function.start);
            long limit = section == null ? function.start : section.address + section.size;
            if (end <= function.start) {
                end = i + 1 < ordered.size() ? ordered.get(i + 1).start : limit;
            }
            if (section != null && end > limit) end = limit;
            if (end <= function.start) end = function.start + (function.thumb ? 2 : 4);
            sized.add(new Function(function.name, function.start, end, function.thumb,
                    function.exported, function.synthetic));
        }
        return Collections.unmodifiableList(sized);
    }

    private void scanPrologues(ElfSection section, Map<Long, Function> found,
                               Set<Long> namedStarts) {
        byte[] bytes = elf.sectionBytes(section);
        boolean bigEndian = !elf.littleEndian;

        if (elf.machine == ElfFile.EM_AARCH64) {
            for (int offset = 0; offset + 4 <= bytes.length; offset += 4) {
                int word = readInt(bytes, offset, bigEndian);
                // stp x29, x30, [sp, #-imm]!
                if ((word & 0xFFC07FFF) != 0xA9807BFD) continue;
                long address = section.address + offset;
                if (namedStarts.contains(address) || found.containsKey(address)) continue;
                found.put(address, new Function("", address, address, false, false, true));
            }
            return;
        }

        if (elf.machine == ElfFile.EM_ARM) {
            for (int offset = 0; offset + 4 <= bytes.length; offset += 4) {
                int word = readInt(bytes, offset, bigEndian);
                // stmdb sp!, {..., lr}
                if ((word & 0xFFFF0000) == 0xE92D0000 && (word & 0x4000) != 0) {
                    long address = section.address + offset;
                    if (!namedStarts.contains(address) && !found.containsKey(address)) {
                        found.put(address, new Function("", address, address, false, false, true));
                    }
                }
            }
            // Thumb push {..., lr} on 2-byte boundaries.
            for (int offset = 0; offset + 2 <= bytes.length; offset += 2) {
                int half = bigEndian
                        ? ((bytes[offset] & 0xff) << 8) | (bytes[offset + 1] & 0xff)
                        : (bytes[offset] & 0xff) | ((bytes[offset + 1] & 0xff) << 8);
                if ((half & 0xFF00) != 0xB500) continue;
                long address = section.address + offset;
                if (namedStarts.contains(address) || found.containsKey(address)) continue;
                found.put(address, new Function("", address, address, true, false, true));
            }
        }
    }

    private List<ElfSymbol> buildImports() {
        List<ElfSymbol> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ElfSymbol symbol : elf.symbols()) {
            if (!symbol.isUndefined()) continue;
            if (symbol.name.isEmpty()) continue;
            if (symbol.binding == ElfSymbol.BIND_LOCAL) continue;
            if (!seen.add(symbol.name)) continue;
            result.add(symbol);
        }
        return Collections.unmodifiableList(result);
    }

    private List<ElfRelocation> buildRelocations() {
        List<ElfRelocation> ordered = new ArrayList<>(elf.relocations());
        Collections.sort(ordered, (a, b) -> Long.compareUnsigned(a.address, b.address));
        return Collections.unmodifiableList(ordered);
    }

    private List<StringItem> buildStrings() {
        List<StringItem> result = new ArrayList<>();
        for (ElfSection section : elf.sections()) {
            if (!section.isAllocated() || section.isNoBits() || section.size == 0) continue;
            if (section.type != ElfSection.TYPE_PROGBITS) continue;
            String name = section.name;
            if (name.equals(".dynstr") || name.equals(".strtab") || name.equals(".shstrtab")
                    || name.equals(".dynsym") || name.equals(".symtab")
                    || name.startsWith(".rel") || name.startsWith(".gnu.hash")
                    || name.equals(".hash") || name.startsWith(".note")) {
                continue;
            }

            byte[] bytes = elf.sectionBytes(section);
            int index = 0;
            while (index < bytes.length) {
                int value = bytes[index] & 0xff;
                if (value < 0x20 || value > 0x7e) {
                    index++;
                    continue;
                }
                int start = index;
                while (index < bytes.length) {
                    int current = bytes[index] & 0xff;
                    if (current < 0x20 || current > 0x7e) break;
                    index++;
                }
                int length = index - start;
                if (length >= MIN_STRING) {
                    String text = new String(bytes, start, length,
                            java.nio.charset.StandardCharsets.US_ASCII);
                    result.add(new StringItem(section.address + start, text, section.name));
                    if (result.size() >= MAX_STRINGS) return Collections.unmodifiableList(result);
                }
            }
        }
        return Collections.unmodifiableList(result);
    }

    private static int readInt(byte[] bytes, int offset, boolean bigEndian) {
        if (bigEndian) {
            return (bytes[offset] & 0xff) << 24 | (bytes[offset + 1] & 0xff) << 16
                    | (bytes[offset + 2] & 0xff) << 8 | (bytes[offset + 3] & 0xff);
        }
        return (bytes[offset + 3] & 0xff) << 24 | (bytes[offset + 2] & 0xff) << 16
                | (bytes[offset + 1] & 0xff) << 8 | (bytes[offset] & 0xff);
    }
}
