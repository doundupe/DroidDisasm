package dev.droiddisasm.elf;

/** Signals a file that cannot be read as an ELF image. */
public class ElfException extends Exception {

    public ElfException(String message) {
        super(message);
    }

    public ElfException(String message, Throwable cause) {
        super(message, cause);
    }
}
