package dev.droiddisasm.elf;

/** One ELF section header. */
public final class ElfSection {

    public static final int TYPE_NULL = 0;
    public static final int TYPE_PROGBITS = 1;
    public static final int TYPE_SYMTAB = 2;
    public static final int TYPE_STRTAB = 3;
    public static final int TYPE_RELA = 4;
    public static final int TYPE_HASH = 5;
    public static final int TYPE_DYNAMIC = 6;
    public static final int TYPE_NOTE = 7;
    public static final int TYPE_NOBITS = 8;
    public static final int TYPE_REL = 9;
    public static final int TYPE_DYNSYM = 11;
    public static final int TYPE_INIT_ARRAY = 14;
    public static final int TYPE_FINI_ARRAY = 15;
    public static final int TYPE_PREINIT_ARRAY = 16;
    public static final int TYPE_GROUP = 17;
    public static final int TYPE_SYMTAB_SHNDX = 18;

    public static final long FLAG_WRITE = 1;
    public static final long FLAG_ALLOC = 2;
    public static final long FLAG_EXEC = 4;

    public final int index;
    public final String name;
    public final int type;
    public final long flags;
    public final long address;
    public final long offset;
    public final long size;
    public final int link;
    public final int info;
    public final long addressAlign;
    public final long entrySize;

    public ElfSection(int index, String name, int type, long flags, long address,
                      long offset, long size, int link, int info,
                      long addressAlign, long entrySize) {
        this.index = index;
        this.name = name;
        this.type = type;
        this.flags = flags;
        this.address = address;
        this.offset = offset;
        this.size = size;
        this.link = link;
        this.info = info;
        this.addressAlign = addressAlign;
        this.entrySize = entrySize;
    }

    public boolean isExecutable() {
        return (flags & FLAG_EXEC) != 0;
    }

    public boolean isWritable() {
        return (flags & FLAG_WRITE) != 0;
    }

    public boolean isAllocated() {
        return (flags & FLAG_ALLOC) != 0;
    }

    public boolean isNoBits() {
        return type == TYPE_NOBITS;
    }

    public boolean containsAddress(long value) {
        if (size == 0) return false;
        return value >= address && value < address + size;
    }
}
