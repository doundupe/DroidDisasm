package dev.droiddisasm.analysis;

/** One printable string found in an allocated section. */
public final class StringItem {

    public final long address;
    public final String text;
    public final String section;

    public StringItem(long address, String text, String section) {
        this.address = address;
        this.text = text;
        this.section = section;
    }
}
