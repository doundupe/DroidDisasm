package dev.droiddisasm.analysis;

import dev.droiddisasm.core.Native;
import dev.droiddisasm.elf.ElfFile;
import dev.droiddisasm.elf.ElfSection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Decodes code on demand through the native Capstone bridge. */
public final class Disassembler {

    private static final int CACHE_LIMIT = 1 << 17;
    private static final int MAX_BLOCK_BYTES = 1 << 18;

    private final ElfFile elf;
    private final boolean arm64;
    private final Map<Long, Instruction> cache = new HashMap<>();

    public Disassembler(ElfFile elf) {
        this.elf = elf;
        this.arm64 = elf.machine == ElfFile.EM_AARCH64;
    }

    public boolean isArm64() {
        return arm64;
    }

    public List<Instruction> decode(long address, int maxInstructions) {
        return decode(address, maxInstructions, false);
    }

    public List<Instruction> decode(long address, int maxInstructions, boolean thumb) {
        if (maxInstructions <= 0) return Collections.emptyList();

        long offset = elf.virtualToFile(address);
        if (offset < 0) return Collections.emptyList();

        long end = address;
        ElfSection section = elf.sectionContaining(address);
        if (section != null) {
            end = section.address + section.size;
        } else {
            for (dev.droiddisasm.elf.ElfSegment segment : elf.segments()) {
                if (segment.containsAddress(address) && segment.fileSize > 0) {
                    end = segment.virtualAddress + segment.fileSize;
                    break;
                }
            }
        }
        if (end <= address) end = address + MAX_BLOCK_BYTES;
        long available = Math.min(end - address, Math.min(MAX_BLOCK_BYTES, elf.size() - offset));

        byte[] buffer = elf.slice(offset, available);
        if (buffer.length == 0) return Collections.emptyList();

        int arch = arm64 ? Native.ARCH_ARM64 : Native.ARCH_ARM;
        int mode = Native.MODE_LITTLE_ENDIAN;
        if (!arm64) mode |= thumb ? Native.MODE_THUMB : Native.MODE_ARM;

        String text = Native.disasm(buffer, address, arch, mode, maxInstructions);
        if (text == null || text.isEmpty()) return Collections.emptyList();

        List<Instruction> result = new ArrayList<>(Math.min(maxInstructions, 256));
        String[] lines = text.split("\n");
        for (String line : lines) {
            if (line.isEmpty()) continue;
            String[] parts = line.split("\t", 5);
            if (parts.length < 5) continue;
            long instructionAddress;
            int size;
            try {
                instructionAddress = Long.parseUnsignedLong(parts[0], 16);
                size = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            Instruction instruction = new Instruction(instructionAddress, size,
                    hexToBytes(parts[2]), parts[3], parts[4], thumb);
            remember(instruction);
            result.add(instruction);
        }
        return result;
    }

    /** Decode a single instruction, reusing the cache when possible. */
    public Instruction at(long address, boolean thumb) {
        Instruction cached = cache.get(address);
        if (cached != null) return cached;
        List<Instruction> decoded = decode(address, 1, thumb);
        if (decoded.isEmpty()) return null;
        Instruction first = decoded.get(0);
        return first.address == address ? first : null;
    }

    /** Number of bytes of the instruction starting at the address, or 0. */
    public int sizeOf(long address, boolean thumb) {
        Instruction instruction = at(address, thumb);
        return instruction == null ? 0 : instruction.size;
    }

    private void remember(Instruction instruction) {
        if (cache.size() >= CACHE_LIMIT) cache.clear();
        cache.put(instruction.address, instruction);
    }

    private static byte[] hexToBytes(String text) {
        int length = text.length() / 2;
        byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            int high = Character.digit(text.charAt(i * 2), 16);
            int low = Character.digit(text.charAt(i * 2 + 1), 16);
            bytes[i] = (byte) ((high << 4) | low);
        }
        return bytes;
    }
}
