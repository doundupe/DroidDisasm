package dev.droiddisasm.export;

import dev.droiddisasm.BuildConfig;
import dev.droiddisasm.analysis.Library;
import dev.droiddisasm.core.Native;
import dev.droiddisasm.elf.ElfSegment;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns the patch list into a GameGuardian Lua script.
 *
 * <p>GameGuardian exposes a library as a list of merged memory ranges, one
 * entry per run of pages with the same protection. The script looks the range
 * up by name and adds the file-relative offset, so the same text works on any
 * device where the library is mapped at a different address.
 */
public final class GgScript {

    private static final String ARM64_DIRECTIVE = "~A8 ";
    private static final String ARM32_DIRECTIVE = "~A4 ";

    private GgScript() {
    }

    private static final class Group {
        final long start;
        final long end;
        final boolean executable;
        final int index;

        Group(long start, long end, boolean executable, int index) {
            this.start = start;
            this.end = end;
            this.executable = executable;
            this.index = index;
        }
    }

    public static String build(Library library) {
        StringBuilder out = new StringBuilder(4096);
        String name = library.displayName();
        out.append("-- DroidDisasm ").append(BuildConfig.VERSION_NAME)
                .append(" — GameGuardian patch script\n");
        out.append("-- target: ").append(name).append('\n');
        out.append("-- patches: ").append(library.patches().size()).append("\n\n");

        if (library.patches().isEmpty()) {
            out.append("-- Apply a patch in DroidDisasm first, then export again.\n");
            return out.toString();
        }

        List<Group> groups = groups(library);
        out.append("local target = \"").append(name.replace("\"", "\\\"")).append("\"\n");
        out.append("local ranges = gg.getRangesList(target)\n");
        out.append("if #ranges == 0 then\n");
        out.append("    gg.toast(\"DroidDisasm: \" .. target .. \" is not loaded\")\n");
        out.append("    return\n");
        out.append("end\n\n");

        Map<Long, Library.Patch> patches = library.patches();
        for (Group group : groups) {
            List<String> lines = new ArrayList<>();
            for (Library.Patch patch : patches.values()) {
                if (patch.address < group.start || patch.address >= group.end) continue;
                collect(lines, library, patch, group);
            }
            if (lines.isEmpty()) continue;

            out.append("-- range ").append(group.index).append(": ")
                    .append(group.executable ? "executable" : "data").append('\n');
            out.append("local base").append(group.index)
                    .append(" = ranges[").append(group.index).append("].start\n");
            out.append("gg.setValues({\n");
            for (String line : lines) {
                out.append("    ").append(line).append('\n');
            }
            out.append("})\n\n");
        }

        out.append("gg.toast(\"DroidDisasm: ").append(patches.size())
                .append(" patch(es) applied\")\n");
        return out.toString();
    }

    private static void collect(List<String> lines, Library library,
                                Library.Patch patch, Group group) {
        String label = patch.label == null || patch.label.isEmpty() ? "patch" : patch.label;
        long offset = patch.address - group.start;
        boolean code = group.executable && library.isExecutableAddress(patch.address);

        if (code) {
            String assembled = disassemble(library, patch);
            if (!assembled.isEmpty()) {
                lines.add("-- " + label);
                for (String instruction : assembled.split("\n")) {
                    String[] parts = instruction.split("\t", 5);
                    if (parts.length < 5) continue;
                    long delta;
                    try {
                        delta = Long.parseLong(parts[0], 16);
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                    String text = (parts[3] + " " + parts[4]).trim()
                            .toUpperCase(Locale.US);
                    lines.add("{address = base" + group.index + " + 0x"
                            + Long.toHexString(offset + delta).toUpperCase(Locale.US)
                            + ", flags = 4, value = \""
                            + (library.isArm64() ? ARM64_DIRECTIVE : ARM32_DIRECTIVE)
                            + text.replace("\"", "") + "\"},");
                }
                return;
            }
        }

        byte[] bytes = patch.after;
        lines.add("-- " + label + " (data)");
        int cursor = 0;
        while (cursor < bytes.length) {
            int remaining = bytes.length - cursor;
            int size = remaining >= 4 ? 4 : (remaining >= 2 ? 2 : 1);
            long value = 0;
            for (int i = 0; i < size; i++) {
                value |= (bytes[cursor + i] & 0xffL) << (8 * i);
            }
            int type = size == 4 ? 4 : (size == 2 ? 2 : 1);
            lines.add("{address = base" + group.index + " + 0x"
                    + Long.toHexString(offset + cursor).toUpperCase(Locale.US)
                    + ", flags = " + type + ", value = "
                    + Long.toUnsignedString(value) + "},");
            cursor += size;
        }
    }

    /** Disassembles the patched bytes at a scratch address and returns records. */
    private static String disassemble(Library library, Library.Patch patch) {
        int arch = library.isArm64() ? Native.ARCH_ARM64 : Native.ARCH_ARM;
        int mode = Native.MODE_LITTLE_ENDIAN;
        boolean thumb = false;
        var function = library.functionAt(patch.address);
        if (!library.isArm64()) {
            thumb = function != null && function.thumb;
            mode |= thumb ? Native.MODE_THUMB : Native.MODE_ARM;
        }
        String text = Native.disasm(patch.after.clone(), 0, arch, mode, 64);
        return text == null ? "" : text;
    }

    /**
     * Groups loadable segments the way the range list merges them: adjacent
     * segments with identical permissions become one entry.
     */
    private static List<Group> groups(Library library) {
        List<Group> groups = new ArrayList<>();
        long start = -1;
        long end = -1;
        boolean executable = false;

        List<ElfSegment> loads = new ArrayList<>();
        for (ElfSegment segment : library.elf().segments()) {
            if (segment.isLoad() && segment.memorySize > 0) loads.add(segment);
        }
        loads.sort((a, b) -> Long.compareUnsigned(a.virtualAddress, b.virtualAddress));

        for (ElfSegment segment : loads) {
            boolean sameRun = start >= 0
                    && segment.virtualAddress == end
                    && segment.isExecutable() == executable;
            if (sameRun) {
                end = segment.virtualAddress + segment.memorySize;
                continue;
            }
            if (start >= 0) {
                groups.add(new Group(start, end, executable, groups.size() + 1));
            }
            start = segment.virtualAddress;
            end = segment.virtualAddress + segment.memorySize;
            executable = segment.isExecutable();
        }
        if (start >= 0) groups.add(new Group(start, end, executable, groups.size() + 1));
        return groups;
    }
}
