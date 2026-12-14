package dev.droiddisasm.elf;

/** One ELF program header. */
public final class ElfSegment {

    public static final int TYPE_LOAD = 1;
    public static final int TYPE_DYNAMIC = 2;
    public static final int TYPE_INTERP = 3;
    public static final int TYPE_NOTE = 4;
    public static final int TYPE_PHDR = 6;
    public static final int TYPE_TLS = 7;
    public static final int TYPE_GNU_EH_FRAME = 0x6474e550;
    public static final int TYPE_GNU_STACK = 0x6474e551;
    public static final int TYPE_GNU_RELRO = 0x6474e552;

    public static final int FLAG_EXEC = 1;
    public static final int FLAG_WRITE = 2;
    public static final int FLAG_READ = 4;

    public final int index;
    public final int type;
    public final int flags;
    public final long offset;
    public final long virtualAddress;
    public final long physicalAddress;
    public final long fileSize;
    public final long memorySize;
    public final long align;

    public ElfSegment(int index, int type, int flags, long offset, long virtualAddress,
                      long physicalAddress, long fileSize, long memorySize, long align) {
        this.index = index;
        this.type = type;
        this.flags = flags;
        this.offset = offset;
        this.virtualAddress = virtualAddress;
        this.physicalAddress = physicalAddress;
        this.fileSize = fileSize;
        this.memorySize = memorySize;
        this.align = align;
    }

    public boolean isLoad() {
        return type == TYPE_LOAD;
    }

    public boolean isExecutable() {
        return (flags & FLAG_EXEC) != 0;
    }

    public boolean isWritable() {
        return (flags & FLAG_WRITE) != 0;
    }

    public boolean containsAddress(long value) {
        if (memorySize == 0) return false;
        return value >= virtualAddress && value < virtualAddress + memorySize;
    }

    public String permissions() {
        StringBuilder text = new StringBuilder(3);
        text.append((flags & FLAG_READ) != 0 ? 'r' : '-');
        text.append((flags & FLAG_WRITE) != 0 ? 'w' : '-');
        text.append((flags & FLAG_EXEC) != 0 ? 'x' : '-');
        return text.toString();
    }
}
