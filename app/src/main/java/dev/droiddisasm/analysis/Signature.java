package dev.droiddisasm.analysis;

import java.util.Locale;

/**
 * Builds a byte signature for a function.
 *
 * <p>Opcode bytes stay literal; instructions whose encoding carries a
 * PC-relative immediate (branches, ADR/ADRP, literal loads, MOVW/MOVT) are
 * replaced with {@code ??} pairs so the signature survives a different link
 * address.
 */
public final class Signature {

    private Signature() {
    }

    public static String of(Library library, Function function, int maxBytes) {
        if (function == null || maxBytes <= 0) return "";
        int length = (int) Math.min(maxBytes, Math.max(0, function.end - function.start));
        if (length <= 0) return "";
        byte[] bytes = library.elf().readVirtual(function.start, length);
        return of(bytes, function.thumb, library.isArm64());
    }

    /** Signature over an already-read instruction range. */
    public static String of(byte[] bytes, boolean thumb, boolean arm64) {
        if (bytes == null || bytes.length == 0) return "";
        int step = thumb ? 2 : 4;
        StringBuilder out = new StringBuilder(bytes.length * 3);
        for (int offset = 0; offset + step <= bytes.length; offset += step) {
            if (isVariable(bytes, offset, step, thumb, arm64)) {
                for (int i = 0; i < step; i++) {
                    if (out.length() > 0) out.append(' ');
                    out.append("??");
                }
            } else {
                for (int i = 0; i < step; i++) {
                    if (out.length() > 0) out.append(' ');
                    out.append(String.format(Locale.US, "%02X", bytes[offset + i] & 0xff));
                }
            }
        }
        return out.toString();
    }

    private static boolean isVariable(byte[] bytes, int offset, int step,
                                      boolean thumb, boolean arm64) {
        int word = (bytes[offset] & 0xff)
                | (bytes[offset + 1] & 0xff) << 8;
        if (step == 2) {
            if (!thumb) return false;
            // Thumb 16-bit unconditional branch.
            return (word & 0xF800) == 0xE000;
        }
        word |= (bytes[offset + 2] & 0xff) << 16 | (bytes[offset + 3] & 0xff) << 24;
        if (arm64) {
            if ((word & 0xFC000000) == 0x14000000) return true; // b
            if ((word & 0xFC000000) == 0x94000000) return true; // bl
            if ((word & 0xFF000010) == 0x54000000) return true; // b.cond
            if ((word & 0x7E000000) == 0x34000000) return true; // cbz / cbnz
            if ((word & 0x7E000000) == 0x36000000) return true; // tbz / tbnz
            if ((word & 0x9F000000) == 0x10000000) return true; // adr
            if ((word & 0x9F000000) == 0x90000000) return true; // adrp
            return (word & 0x3B000000) == 0x18000000;            // ldr literal
        }
        if ((word & 0x0E000000) == 0x0A000000) return true;      // b / bl
        if ((word & 0x0FF00000) == 0x03000000) return true;      // movw
        return (word & 0x0FF00000) == 0x03400000;                // movt
    }
}
