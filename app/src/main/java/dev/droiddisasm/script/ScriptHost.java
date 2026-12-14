package dev.droiddisasm.script;

import dev.droiddisasm.analysis.Function;
import dev.droiddisasm.analysis.Instruction;
import dev.droiddisasm.analysis.Library;
import dev.droiddisasm.analysis.Pseudocode;
import dev.droiddisasm.analysis.StringItem;
import dev.droiddisasm.elf.ElfSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Java surface behind the droiddisasm Python module. Every method here is
 * called from a script thread, so it only touches the library's in-memory
 * image and reports changes through the panel callback.
 */
public final class ScriptHost {

    public interface Listener {
        void print(String text, boolean error);

        boolean isBookmarked(long address);

        void setBookmarked(long address, boolean on);

        void changed();
    }

    private static final int MAX_DISASM = 100_000;
    private static final int MAX_READ = 16 * 1024 * 1024;
    private static final int MAX_STRINGS = 100_000;
    private static final int MAX_XREF_SCAN = 4_000_000;

    private final String name;
    private final Library library;
    private final Listener listener;

    private volatile boolean cancelled;
    private boolean changed;

    public ScriptHost(String name, Library library, Listener listener) {
        this.name = name;
        this.library = library;
        this.listener = listener;
    }

    // ---------------------------------------------------------------- reading

    public String libraryName() {
        requireLibrary();
        return name == null ? "" : name;
    }

    public String architecture() {
        requireLibrary();
        return library.isArm64() ? "arm64" : "arm";
    }

    public boolean hasLibrary() {
        return library != null;
    }

    public String[] functions() {
        requireLibrary();
        List<Function> functions = library.functions();
        String[] rows = new String[functions.size()];
        for (int i = 0; i < rows.length; i++) rows[i] = row(functions.get(i));
        return rows;
    }

    public String functionNamed(String wanted) {
        requireLibrary();
        if (wanted == null) return null;
        for (Function function : library.functions()) {
            if (library.nameOf(function).equals(wanted)
                    || function.displayName().equals(wanted)) return row(function);
        }
        return null;
    }

    public String functionAt(long address) {
        requireLibrary();
        Function function = library.functionAt(address);
        return function == null ? null : row(function);
    }

    public String[] strings(String containing) {
        requireLibrary();
        String needle = containing == null ? "" : containing.toLowerCase(Locale.ROOT);
        List<String> rows = new ArrayList<>();
        for (StringItem item : library.strings()) {
            if (needle.isEmpty() || item.text.toLowerCase(Locale.ROOT).contains(needle)) {
                rows.add(library.elf().virtualToFile(item.address) + "\t"
                        + item.address + "\t" + clean(item.text));
                if (rows.size() >= MAX_STRINGS) break;
            }
        }
        return rows.toArray(new String[0]);
    }

    public String[] disassemble(long address, int count) {
        requireLibrary();
        Function function = library.functionAt(address);
        boolean thumb = function != null && function.thumb;
        if (address < 0) {
            report("No code at " + hex(address));
            return null;
        }
        int limit = Math.min(Math.max(count, 0), MAX_DISASM);
        List<Instruction> instructions = library.disassembler()
                .decode(address, limit, thumb);
        if (instructions.isEmpty()) {
            report("No code at " + hex(address));
            return null;
        }
        String[] rows = new String[instructions.size()];
        for (int i = 0; i < rows.length; i++) {
            Instruction instruction = instructions.get(i);
            String note = library.commentAt(instruction.address);
            rows[i] = instruction.address + "\t" + instruction.size + "\t"
                    + clean(instruction.mnemonic) + "\t" + clean(instruction.operands)
                    + "\t\t" + (note == null ? "" : clean(note));
        }
        return rows;
    }

    public String pseudocode(long address) {
        requireLibrary();
        if (!library.isArm64()) {
            report("Pseudocode is only available for ARM64.");
            return null;
        }
        Function function = library.functionAt(address);
        if (function == null) {
            report("No function at " + hex(address));
            return null;
        }
        return Pseudocode.generate(library, function);
    }

    public long[] xrefs(long target, int limit) {
        requireLibrary();
        int cap = Math.min(Math.max(limit, 0), 100_000);
        List<Long> found = new ArrayList<>();
        int scanned = 0;
        String needle = "0x" + Long.toHexString(target);
        for (ElfSection section : library.elf().sections()) {
            if (!section.isExecutable() || section.size == 0) continue;
            int chunk = Math.min((int) Math.min(section.size, 1 << 20), MAX_XREF_SCAN);
            List<Instruction> instructions = library.disassembler()
                    .decode(section.address, Math.min(chunk / 2, 200_000));
            for (Instruction instruction : instructions) {
                scanned++;
                boolean hit = instruction.branchTarget == target
                        || instruction.operands.toLowerCase(Locale.ROOT).contains(needle);
                if (hit) {
                    found.add(instruction.address);
                    if (found.size() >= cap) break;
                }
                if (scanned >= MAX_XREF_SCAN) break;
            }
            if (found.size() >= cap || scanned >= MAX_XREF_SCAN) break;
        }
        long[] result = new long[found.size()];
        for (int i = 0; i < result.length; i++) result[i] = found.get(i);
        return result;
    }

    public long[] findBytes(String pattern, int limit) {
        requireLibrary();
        byte[] mask;
        byte[] values;
        Parse parsed = parsePattern(pattern);
        if (parsed == null) {
            report("Invalid byte pattern: " + pattern);
            return null;
        }
        values = parsed.values;
        mask = parsed.mask;
        int cap = Math.min(Math.max(limit, 0), 100_000);
        byte[] data = library.originalBytes();
        List<Long> found = new ArrayList<>();
        int last = data.length - values.length;
        outer:
        for (int offset = 0; offset <= last; offset++) {
            for (int i = 0; i < values.length; i++) {
                if (mask[i] != 0 && data[offset + i] != values[i]) continue outer;
            }
            long address = library.elf().fileToVirtual(offset);
            if (address >= 0) found.add(address);
            if (found.size() >= cap) break;
        }
        long[] result = new long[found.size()];
        for (int i = 0; i < result.length; i++) result[i] = found.get(i);
        return result;
    }

    public byte[] read(long address, int size) {
        requireLibrary();
        if (size < 0 || size > MAX_READ) {
            report("Invalid size: " + size);
            return null;
        }
        long file = library.elf().virtualToFile(address);
        if (file < 0 || file + size > library.originalBytes().length) {
            throw new IllegalArgumentException("Cannot read " + size
                    + " bytes at " + hex(address));
        }
        byte[] result = new byte[size];
        System.arraycopy(library.originalBytes(), (int) file, result, 0, size);
        return result;
    }

    public long offsetOf(long address) {
        requireLibrary();
        return library.elf().virtualToFile(address);
    }

    // --------------------------------------------------------------- changing

    public void rename(long address, String newName) {
        requireLibrary();
        Function function = library.functionStartingAt(address);
        if (function == null) {
            report("No function starts at " + hex(address));
            return;
        }
        String text = newName == null ? "" : clean(newName).trim();
        library.rename(address, text);
        changed = true;

    }

    public void comment(long address, String text) {
        requireLibrary();
        library.setComment(address, text == null ? "" : text.trim());
        changed = true;

    }

    public void bookmark(long address, boolean on) {
        requireLibrary();
        listener.setBookmarked(address, on);
        changed = true;

    }

    public void patch(long address, String kind, String argument) {
        requireLibrary();
        String op = kind == null ? "" : kind.toUpperCase(Locale.ROOT);
        Function function = library.functionAt(address);
        boolean thumb = function != null && function.thumb;
        byte[] bytes = null;
        String label = op;
        long at = address;

        switch (op) {
            case "BYTES": {
                byte[] parsed = parseBytes(argument);
                if (parsed == null) {
                    throw new IllegalArgumentException("Invalid bytes: " + argument);
                }
                bytes = parsed;
                break;
            }
            case "NOP": {
                Instruction instruction = library.disassembler().at(address, thumb);
                bytes = encodeNop(address, instruction);
                break;
            }
            case "INVERT": {
                Instruction instruction = library.disassembler().at(address, thumb);
                bytes = encodeInvert(address, instruction);
                if (bytes == null) {
                    throw new IllegalArgumentException("Not a conditional branch ("
                            + hex(address) + ")");
                }
                break;
            }
            case "ALWAYS": {
                Instruction instruction = library.disassembler().at(address, thumb);
                bytes = encodeAlways(address, instruction);
                if (bytes == null) {
                    throw new IllegalArgumentException("Not a branch (" + hex(address) + ")");
                }
                break;
            }
            case "RETURN":
            case "RETURN_TRUE":
            case "RETURN_FALSE":
            case "RETURN_INT":
            case "RETURN_FLOAT": {
                if (function == null) {
                    throw new IllegalArgumentException("No function at " + hex(address));
                }
                at = function.start;
                if (op.equals("RETURN")) {
                    bytes = encodeReturn(function);
                } else if (op.equals("RETURN_TRUE")) {
                    bytes = encodeReturnValue(function, 1);
                } else if (op.equals("RETURN_FALSE")) {
                    bytes = encodeReturnValue(function, 0);
                } else if (op.equals("RETURN_INT")) {
                    bytes = encodeReturnInt(function, parseInt(argument));
                } else {
                    bytes = encodeReturnFloat(function, parseFloat(argument));
                }
                break;
            }
            default:
                throw new IllegalArgumentException("Unknown patch kind: " + kind);
        }

        Library.Patch result = library.patch(at, bytes, label);
        if (result == null) {
            throw new IllegalArgumentException("Cannot patch at " + hex(at));
        }
        changed = true;

    }

    public int unpatch(long address, int size) {
        requireLibrary();
        if (size <= 0) return 0;
        List<Long> starts = new ArrayList<>();
        for (Library.Patch patch : library.patches().values()) {
            long start = patch.address;
            long end = start + patch.after.length;
            if (start < address + size && end > address) starts.add(start);
        }
        int undone = 0;
        for (long start : starts) {
            if (library.revertPatch(start)) undone++;
        }
        if (undone > 0) {
            changed = true;

        }
        return undone;
    }

    // ------------------------------------------------------------ run control

    public void cancel() {
        cancelled = true;
    }

    public boolean cancelled() {
        return cancelled;
    }

    public boolean changed() {
        return changed;
    }

    public void print(String text, boolean error) {
        listener.print(text, error);
    }

    // ----------------------------------------------------------------- helpers

    private String row(Function function) {
        String traits = "";
        return function.start + "\t" + function.size() + "\t"
                + clean(library.nameOf(function)) + "\t" + traits + "\t0";
    }

    private void requireLibrary() {
        if (library == null) throw new IllegalStateException("Open a library first.");
    }

    private void report(String text) {
        listener.print(text + "\n", true);
    }

    private static String clean(String text) {
        return text.replace('\t', ' ').replace('\n', ' ');
    }

    private static String hex(long value) {
        return "0x" + Long.toHexString(value);
    }

    private static int parseInt(String text) {
        try {
            return Integer.decode(text.trim());
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static float parseFloat(String text) {
        try {
            return Float.parseFloat(text.trim());
        } catch (RuntimeException ignored) {
            return 0f;
        }
    }

    private static final class Parse {
        final byte[] values;
        final byte[] mask;

        Parse(byte[] values, byte[] mask) {
            this.values = values;
            this.mask = mask;
        }
    }

    private static Parse parsePattern(String text) {
        return parsePattern(text, true);
    }

    private static Parse parsePattern(String text, boolean allowWildcards) {
        if (text == null) return null;
        String clean = text.replace(",", " ").replace("0x", "").trim();
        if (clean.isEmpty()) return null;
        String[] parts = clean.split("\\s+");
        byte[] values = new byte[parts.length];
        byte[] mask = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (allowWildcards && (part.equals("?") || part.equals("??"))) {
                values[i] = 0;
                mask[i] = 0;
                continue;
            }
            if (part.length() != 2) return null;
            int high = Character.digit(part.charAt(0), 16);
            int low = Character.digit(part.charAt(1), 16);
            if (high < 0 || low < 0) return null;
            values[i] = (byte) ((high << 4) | low);
            mask[i] = 1;
        }
        return new Parse(values, mask);
    }

    private static byte[] parseBytes(String text) {
        Parse parsed = parsePattern(text, false);
        return parsed == null ? null : parsed.values;
    }

    // ---------------------------------------------------------- patch encoders

    private byte[] encodeNop(long address, Instruction instruction) {
        if (library.isArm64()) return le32(0xD503201F);
        boolean thumb = instruction != null && instruction.thumb;
        if (!thumb) return le32(0xE1A00000);
        if (instruction != null && instruction.size >= 4) return le16(0xBF00, 0xBF00);
        return le16(0xBF00);
    }

    private byte[] encodeInvert(long address, Instruction instruction) {
        if (instruction == null) return null;
        byte[] raw = instruction.bytes;
        if (library.isArm64()) {
            if (raw.length < 4) return null;
            int word = read32(raw);
            int condition = word & 0xF;
            if ((word & 0xFF000000) != 0x54000000 && (word & 0x7E000000) != 0x34000000) {
                return null;
            }
            condition ^= 1;
            word = (word & ~0xF) | condition;
            return le32(word);
        }
        if (instruction.thumb) {
            if (raw.length < 2) return null;
            int half = read16(raw);
            if ((half & 0xF000) != 0xD000) return null;
            int condition = (half >> 8) & 0xF;
            if (condition >= 0xE) return null;
            return le16((half & ~0x0F00) | ((condition ^ 1) << 8));
        }
        if (raw.length < 4) return null;
        int word = read32(raw);
        if ((word & 0x0E000000) != 0x0A000000 || (word & 0x01000000) != 0) return null;
        int condition = (word >> 28) & 0xF;
        if (condition >= 0xE) return null;
        return le32((word & 0x0FFFFFFF) | ((condition ^ 1) << 28));
    }

    private byte[] encodeAlways(long address, Instruction instruction) {
        if (instruction == null || instruction.branchTarget < 0) return null;
        long delta = instruction.branchTarget - address;
        if (library.isArm64()) {
            if ((delta & 3) != 0) return null;
            int imm26 = (int) (delta >> 2);
            if (imm26 < -0x2000000 || imm26 > 0x1FFFFFF) return null;
            return le32(0x14000000 | (imm26 & 0x03FFFFFF));
        }
        if (instruction.thumb) {
            if (instruction.size != 2) return null;
            if ((delta & 1) != 0 || delta < -2048 || delta > 2046) return null;
            int imm11 = (int) (delta >> 1);
            return le16(0xE000 | (imm11 & 0x7FF));
        }
        if ((delta & 3) != 0) return null;
        int imm24 = (int) (delta >> 2);
        if (imm24 < -0x800000 || imm24 > 0x7FFFFF) return null;
        return le32(0xEA000000 | (imm24 & 0xFFFFFF));
    }

    private byte[] encodeReturn(Function function) {
        if (library.isArm64()) return le32(0xD65F03C0);
        if (function != null && function.thumb) return le16(0x4770);
        return le32(0xE12FFF1E);
    }

    private byte[] encodeReturnValue(Function function, int value) {
        if (library.isArm64()) {
            return le32(0x52800000 | ((value & 1) << 5), 0xD65F03C0);
        }
        if (function != null && function.thumb) {
            return le16(0x2000 | (value & 1), 0x4770);
        }
        return le32(0xE3A00000 | (value & 1), 0xE12FFF1E);
    }

    private byte[] encodeReturnInt(Function function, int value) {
        if (library.isArm64()) {
            int low = value & 0xFFFF;
            int high = (value >>> 16) & 0xFFFF;
            if (high == 0) {
                return le32(0x52800000 | (low << 5), 0xD65F03C0);
            }
            return le32(0x52800000 | (low << 5),
                    0x72A00000 | (high << 5), 0xD65F03C0);
        }
        if (function != null && function.thumb) {
            if (value >= 0 && value <= 255) {
                return le16(0x2000 | (value & 0xFF), 0x4770);
            }
            int low = value & 0xFF;
            int high = (value >>> 8) & 0xFF;
            int first = 0x2000 | low;
            int second = 0x0200 | (high & 0x7F);
            if (high == 0) return le16(first, second, 0x4770);
            int first2 = 0x0400 | low;
            int second2 = 0x0200 | ((high >>> 1) & 0x7F);
            return le16(first2, second2, first, second, 0x4770);
        }
        int low = value & 0xFFFF;
        int high = (value >>> 16) & 0xFFFF;
        int movw = 0xE3000000 | ((low & 0xF000) << 4) | (low & 0xFFF);
        if (high == 0) return le32(movw, 0xE12FFF1E);
        int movt = 0xE3400000 | ((high & 0xF000) << 4) | (high & 0xFFF);
        return le32(movw, movt, 0xE12FFF1E);
    }

    private byte[] encodeReturnFloat(Function function, float value) {
        int bits = Float.floatToRawIntBits(value);
        if (library.isArm64()) {
            int low = bits & 0xFFFF;
            int high = (bits >>> 16) & 0xFFFF;
            if (high == 0) {
                return le32(0x1C000040, 0xD65F03C0);
            }
            return le32(0x52900000 | (low << 5),
                    0x72A00000 | (high << 5), 0x1C000040, 0xD65F03C0);
        }
        byte[] halves = new byte[8];
        int low = bits & 0xFFFF;
        int high = (bits >>> 16) & 0xFFFF;
        halves[0] = (byte) low;
        halves[1] = (byte) (low >>> 8);
        halves[2] = (byte) high;
        halves[3] = (byte) (high >>> 8);
        halves[4] = (byte) 0x00;
        halves[5] = (byte) 0x00;
        halves[6] = (byte) 0x1F;
        halves[7] = (byte) 0xE5;
        byte[] result = new byte[12];
        System.arraycopy(halves, 0, result, 0, 4);
        result[4] = 0x00;
        result[5] = (byte) 0x00;
        result[6] = (byte) 0x9F;
        result[7] = (byte) 0xE5;
        result[8] = 0x1E;
        result[9] = (byte) 0xFF;
        result[10] = 0x2F;
        result[11] = (byte) 0xE1;
        return result;
    }

    private static int read16(byte[] bytes) {
        return (bytes[0] & 0xff) | ((bytes[1] & 0xff) << 8);
    }

    private static int read32(byte[] bytes) {
        return (bytes[0] & 0xff) | ((bytes[1] & 0xff) << 8)
                | ((bytes[2] & 0xff) << 16) | ((bytes[3] & 0xff) << 24);
    }

    private static byte[] le16(int... values) {
        byte[] out = new byte[values.length * 2];
        for (int i = 0; i < values.length; i++) {
            out[i * 2] = (byte) values[i];
            out[i * 2 + 1] = (byte) (values[i] >>> 8);
        }
        return out;
    }

    private static byte[] le32(int... values) {
        byte[] out = new byte[values.length * 4];
        for (int i = 0; i < values.length; i++) {
            out[i * 4] = (byte) values[i];
            out[i * 4 + 1] = (byte) (values[i] >>> 8);
            out[i * 4 + 2] = (byte) (values[i] >>> 16);
            out[i * 4 + 3] = (byte) (values[i] >>> 24);
        }
        return out;
    }
}
