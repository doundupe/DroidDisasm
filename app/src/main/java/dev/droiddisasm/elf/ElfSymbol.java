package dev.droiddisasm.elf;

/** One entry from .symtab or .dynsym. */
public final class ElfSymbol {

    public static final int TYPE_NOTYPE = 0;
    public static final int TYPE_OBJECT = 1;
    public static final int TYPE_FUNC = 2;
    public static final int TYPE_SECTION = 3;
    public static final int TYPE_FILE = 4;
    public static final int TYPE_COMMON = 5;
    public static final int TYPE_TLS = 6;
    public static final int TYPE_GNU_IFUNC = 10;

    public static final int BIND_LOCAL = 0;
    public static final int BIND_GLOBAL = 1;
    public static final int BIND_WEAK = 2;

    public static final int SHN_UNDEF = 0;

    public final String name;
    public final long value;
    public final long size;
    public final int binding;
    public final int type;
    public final int visibility;
    public final int sectionIndex;
    public final boolean thumb;
    public final boolean dynamic;

    public ElfSymbol(String name, long value, long size, int binding, int type,
                     int visibility, int sectionIndex, boolean thumb, boolean dynamic) {
        this.name = name;
        this.value = value;
        this.size = size;
        this.binding = binding;
        this.type = type;
        this.visibility = visibility;
        this.sectionIndex = sectionIndex;
        this.thumb = thumb;
        this.dynamic = dynamic;
    }

    public boolean isFunction() {
        return type == TYPE_FUNC || type == TYPE_GNU_IFUNC;
    }

    public boolean isObject() {
        return type == TYPE_OBJECT;
    }

    public boolean isUndefined() {
        return sectionIndex == SHN_UNDEF;
    }

    /** Value with the ARM Thumb bit cleared. */
    public long address() {
        return value & ~1L;
    }

    public String typeName() {
        switch (type) {
            case TYPE_NOTYPE:
                return "NOTYPE";
            case TYPE_OBJECT:
                return "OBJECT";
            case TYPE_FUNC:
                return "FUNC";
            case TYPE_SECTION:
                return "SECTION";
            case TYPE_FILE:
                return "FILE";
            case TYPE_COMMON:
                return "COMMON";
            case TYPE_TLS:
                return "TLS";
            case TYPE_GNU_IFUNC:
                return "IFUNC";
            default:
                return "TYPE_" + type;
        }
    }

    public String bindingName() {
        switch (binding) {
            case BIND_LOCAL:
                return "LOCAL";
            case BIND_GLOBAL:
                return "GLOBAL";
            case BIND_WEAK:
                return "WEAK";
            default:
                return "BIND_" + binding;
        }
    }
}
