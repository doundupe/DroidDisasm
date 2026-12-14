package dev.droiddisasm.core;

/** Low-level bridge to the vendored Capstone build. */
public final class Native {

    static {
        System.loadLibrary("droiddisasm_core");
    }

    public static final int ARCH_ARM = archArm();
    public static final int ARCH_ARM64 = archArm64();

    public static final int MODE_ARM = modeArm();
    public static final int MODE_THUMB = modeThumb();
    public static final int MODE_LITTLE_ENDIAN = modeLittleEndian();

    private Native() {
    }

    /**
     * Decode a byte buffer into tab-separated records:
     * address (hex), size, bytes (hex), mnemonic, operands.
     */
    public static native String disasm(byte[] code, long address, int arch, int mode, int maxInsns);

    public static native String capstoneVersion();

    private static native int archArm();

    private static native int archArm64();

    private static native int modeArm();

    private static native int modeThumb();

    private static native int modeLittleEndian();
}
