package dev.droiddisasm.il2cpp;

import dev.droiddisasm.analysis.Library;
import dev.droiddisasm.analysis.StringItem;
import dev.droiddisasm.elf.ElfFile;
import dev.droiddisasm.elf.ElfSection;

import java.util.HashMap;
import java.util.Map;

/**
 * Connects global-metadata.dat to an ARM64 libil2cpp.so using the two runtime
 * tables Unity keeps in .data: CodeGenModules (module name, method pointer
 * count, method pointer array) and MetadataRegistration (field offset arrays).
 */
public final class Il2CppResolver {

    private static final long MAX_METHODS = 4_000_000;

    private Il2CppResolver() {
    }

    public static void resolve(Library library) {
        Metadata metadata = library.metadata();
        if (metadata == null || !library.isArm64()) return;
        ElfFile elf = library.elf();

        Map<String, long[]> modules = findCodeGenModules(library, metadata);
        long[] fieldTables = findFieldOffsetTable(elf, metadata.typeCount());

        for (Metadata.Type type : metadata.types()) {
            if (fieldTables != null && type.index < fieldTables.length) {
                long pointer = fieldTables[type.index];
                if (pointer != 0) {
                    for (Metadata.Field field : type.fields()) {
                        long at = pointer + (long) field.index * 4;
                        if (elf.virtualToFile(at) < 0) continue;
                        int offset = elf.readIntVirtual(at);
                        if (offset >= 0) field.offset = offset;
                    }
                }
            }

            long[] module = modules.get(type.assembly);
            if (module == null) continue;
            for (Metadata.Method method : type.methods()) {
                int index = (method.token & 0xFFFFFF) - 1;
                if (index < 0 || index >= module[1]) continue;
                long at = module[0] + (long) index * 8;
                if (elf.virtualToFile(at) < 0) continue;
                long address = readPtr(elf, at);
                if (address == 0) continue;
                if (elf.virtualToFile(address) < 0) continue;
                if (!library.isExecutableAddress(address)) continue;
                method.address = address;
            }
        }
    }

    private static Map<String, long[]> findCodeGenModules(Library library, Metadata metadata) {
        Map<String, long[]> result = new HashMap<>();
        for (String image : metadata.imageNames()) {
            if (image == null || image.isEmpty()) continue;
            long nameAddress = -1;
            for (StringItem item : library.strings()) {
                if (item.text.equals(image)) {
                    nameAddress = item.address;
                    break;
                }
            }
            if (nameAddress < 0) continue;
            long[] module = findModule(library.elf(), nameAddress);
            if (module != null) result.put(image, module);
        }
        return result;
    }

    private static long[] findModule(ElfFile elf, long nameAddress) {
        if (elf.virtualToFile(nameAddress) < 0) return null;
        for (ElfSection section : elf.sections()) {
            if (!section.isAllocated() || section.isNoBits() || section.size < 32) continue;
            byte[] bytes = elf.sectionBytes(section);
            for (int offset = 0; offset + 32 <= bytes.length; offset += 8) {
                if (read64(bytes, offset) != nameAddress) continue;
                long struct = section.address + offset;
                int count = read32(bytes, offset + 8);
                if (count <= 0 || count > MAX_METHODS) continue;
                long pointers = read64(bytes, offset + 16);
                if (pointers == 0 || elf.virtualToFile(pointers) < 0) continue;
                if (elf.virtualToFile(pointers + (long) (count - 1) * 8) < 0) continue;
                return new long[]{pointers, count};
            }
        }
        return null;
    }

    /** MetadataRegistration: type count appears twice, 16 bytes apart. */
    private static long[] findFieldOffsetTable(ElfFile elf, int typeCount) {
        if (typeCount <= 0) return null;
        for (ElfSection section : elf.sections()) {
            if (!section.isAllocated() || section.isNoBits() || section.size < 32) continue;
            if (section.isExecutable()) continue;
            byte[] bytes = elf.sectionBytes(section);
            for (int offset = 0; offset + 32 <= bytes.length; offset += 8) {
                if (read32(bytes, offset) != typeCount) continue;
                if (read32(bytes, offset + 16) != typeCount) continue;
                long table = read64(bytes, offset + 8);
                if (table == 0 || elf.virtualToFile(table) < 0) continue;
                if (elf.virtualToFile(table + (long) typeCount * 8 - 8) < 0) continue;
                long[] pointers = new long[typeCount];
                boolean any = false;
                for (int i = 0; i < typeCount; i++) {
                    long value = readPtr(elf, table + (long) i * 8);
                    pointers[i] = value;
                    if (value != 0 && elf.virtualToFile(value) >= 0) any = true;
                }
                if (any) return pointers;
            }
        }
        return null;
    }

    private static long readPtr(ElfFile elf, long address) {
        long file = elf.virtualToFile(address);
        if (file < 0 || file + 8 > elf.size()) return 0;
        byte[] bytes = elf.readVirtual(address, 8);
        return read64(bytes, 0);
    }

    private static int read32(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff) | (bytes[offset + 1] & 0xff) << 8
                | (bytes[offset + 2] & 0xff) << 16 | (bytes[offset + 3] & 0xff) << 24;
    }

    private static long read64(byte[] bytes, int offset) {
        long value = 0;
        for (int i = 7; i >= 0; i--) {
            value = (value << 8) | (bytes[offset + i] & 0xff);
        }
        return value;
    }
}
