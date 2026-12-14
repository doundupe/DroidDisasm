package dev.droiddisasm.analysis;

import java.util.Locale;

/** A single decoded instruction. */
public final class Instruction {

    public final long address;
    public final int size;
    public final byte[] bytes;
    public final String mnemonic;
    public final String operands;
    public final boolean thumb;

    /** Absolute branch/call target, or -1 when the instruction has none. */
    public final long branchTarget;

    public final boolean branch;
    public final boolean call;
    public final boolean returns;
    public final boolean conditional;

    public Instruction(long address, int size, byte[] bytes, String mnemonic,
                       String operands, boolean thumb) {
        this.address = address;
        this.size = size;
        this.bytes = bytes;
        this.mnemonic = mnemonic;
        this.operands = operands;
        this.thumb = thumb;
        this.branchTarget = parseTarget(mnemonic, operands);
        this.branch = isBranchMnemonic(mnemonic);
        this.call = mnemonic.equals("bl") || mnemonic.equals("blx")
                || mnemonic.equals("blr") || mnemonic.equals("blx");
        this.returns = mnemonic.equals("ret") || mnemonic.equals("retaa")
                || mnemonic.equals("retab") || mnemonic.equals("eret")
                || mnemonic.equals("bx") && operands.trim().equals("lr")
                || mnemonic.equals("pop") && operands.contains("pc");
        this.conditional = isConditionalMnemonic(mnemonic);
    }

    public boolean fallsThrough() {
        return !returns && !(branch && !conditional && !call);
    }

    public String text() {
        return operands.isEmpty() ? mnemonic : mnemonic + " " + operands;
    }

    public String bytesText() {
        StringBuilder text = new StringBuilder(bytes.length * 3);
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) text.append(' ');
            text.append(String.format(Locale.US, "%02x", bytes[i] & 0xff));
        }
        return text.toString();
    }

    private static long parseTarget(String mnemonic, String operands) {
        if (!isBranchMnemonic(mnemonic) && !mnemonic.equals("adr") && !mnemonic.equals("adrp")) {
            return -1;
        }
        String text = operands.trim();
        // The branch destination is the last immediate operand: tbz/tbnz carry
        // the tested bit number before the label.
        int hash = text.lastIndexOf('#');
        int start = hash < 0 ? 0 : hash + 1;
        if (!text.startsWith("0x", start)) return -1;
        int end = start + 2;
        while (end < text.length() && isHex(text.charAt(end))) end++;
        if (end == start + 2) return -1;
        try {
            return Long.parseUnsignedLong(text.substring(start + 2, end), 16);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static boolean isHex(char value) {
        return value >= '0' && value <= '9'
                || value >= 'a' && value <= 'f'
                || value >= 'A' && value <= 'F';
    }

    private static boolean isBranchMnemonic(String mnemonic) {
        if (mnemonic.equals("b") || mnemonic.equals("bl") || mnemonic.equals("blx")
                || mnemonic.equals("bx") || mnemonic.equals("br")
                || mnemonic.equals("blr") || mnemonic.equals("cbz")
                || mnemonic.equals("cbnz") || mnemonic.equals("tbz")
                || mnemonic.equals("tbnz")) {
            return true;
        }
        return mnemonic.length() > 2 && mnemonic.charAt(0) == 'b'
                && mnemonic.charAt(1) == '.';
    }

    private static boolean isConditionalMnemonic(String mnemonic) {
        if (mnemonic.equals("cbz") || mnemonic.equals("cbnz")
                || mnemonic.equals("tbz") || mnemonic.equals("tbnz")) {
            return true;
        }
        if (mnemonic.startsWith("b.")) return true;
        // AArch32 conditional branches: bne, beq, blt, bhi ...
        if (mnemonic.length() == 3 && mnemonic.charAt(0) == 'b') {
            String condition = mnemonic.substring(1);
            return condition.equals("eq") || condition.equals("ne") || condition.equals("cs")
                    || condition.equals("hs") || condition.equals("cc") || condition.equals("lo")
                    || condition.equals("mi") || condition.equals("pl") || condition.equals("vs")
                    || condition.equals("vc") || condition.equals("hi") || condition.equals("ls")
                    || condition.equals("ge") || condition.equals("lt") || condition.equals("gt")
                    || condition.equals("le") || condition.equals("al");
        }
        return false;
    }
}
