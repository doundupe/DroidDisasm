package dev.droiddisasm.elf;

/** One entry from an ELF relocation section. */
public final class ElfRelocation {

    public final long address;
    public final int type;
    public final long addend;
    public final String symbol;
    public final String sectionName;
    public final boolean hasAddend;
    public final boolean dynamic;

    public ElfRelocation(long address, int type, long addend, String symbol,
                         String sectionName, boolean hasAddend, boolean dynamic) {
        this.address = address;
        this.type = type;
        this.addend = addend;
        this.symbol = symbol;
        this.sectionName = sectionName;
        this.hasAddend = hasAddend;
        this.dynamic = dynamic;
    }

    public String typeName(int machine) {
        if (machine == ElfFile.EM_AARCH64) {
            switch (type) {
                case 0: return "NONE";
                case 257: return "ABS64";
                case 258: return "ABS32";
                case 259: return "ABS16";
                case 260: return "PREL64";
                case 261: return "PREL32";
                case 262: return "PREL16";
                case 1024: return "COPY";
                case 1025: return "GLOB_DAT";
                case 1026: return "JUMP_SLOT";
                case 1027: return "RELATIVE";
                case 1028: return "TLS_DTPMOD64";
                case 1029: return "TLS_DTPREL64";
                case 1030: return "TLS_TPREL64";
                case 1031: return "TLSDESC";
                case 1032: return "IRELATIVE";
                case 1033: return "TLSDESC";
                default: return "R_AARCH64_" + type;
            }
        }
        switch (type) {
            case 0: return "NONE";
            case 2: return "ABS32";
            case 3: return "REL32";
            case 20: return "TLS_DESC";
            case 21: return "GLOB_DAT";
            case 22: return "JUMP_SLOT";
            case 23: return "RELATIVE";
            case 24: return "COPY";
            case 25: return "TLS_TPREL32";
            case 26: return "TLS_DTPMOD32";
            case 27: return "TLS_DTPOFF32";
            case 30: return "TLS_TPOFF32";
            case 160: return "IRELATIVE";
            case 161: return "SYM_OFF32";
            case 162: return "TLS_TPREL32";
            case 163: return "TLSDESC";
            default: return "R_ARM_" + type;
        }
    }
}
