package dev.droiddisasm.analysis;

/** One function region shown in the Functions window. */
public final class Function {

    public final String name;
    public final long start;
    public final long end;
    public final boolean thumb;
    public final boolean exported;
    public final boolean synthetic;

    public Function(String name, long start, long end, boolean thumb,
                    boolean exported, boolean synthetic) {
        this.name = name;
        this.start = start;
        this.end = end;
        this.thumb = thumb;
        this.exported = exported;
        this.synthetic = synthetic;
    }

    public long size() {
        return Math.max(0, end - start);
    }

    public String displayName() {
        String base = name == null || name.isEmpty() ? "sub_" + Long.toHexString(start) : name;
        return Demangler.display(base);
    }
}
