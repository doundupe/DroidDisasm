package dev.asmbench.export;

import dev.asmbench.analysis.Library;
import dev.asmbench.il2cpp.Metadata;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes the loaded metadata as a C#-style API listing.
 *
 * <p>The runtime dumper in other tools walks live objects; this pass reads the
 * same type, field, and method tables straight from global-metadata.dat, which
 * needs no running game and gives stable output for the same build.
 */
public final class ApiDump {

    private ApiDump() {
    }

    public static String build(Library library) {
        Metadata metadata = library.metadata();
        if (metadata == null) return "// No IL2CPP metadata is loaded.\n";

        StringBuilder out = new StringBuilder(1 << 20);
        out.append("// AsmBench API dump\n");
        out.append("// library  : ").append(library.displayName()).append('\n');
        out.append("// arch     : ").append(library.architecture()).append('\n');
        out.append("// metadata : v").append(metadata.version)
                .append(", ").append(metadata.imageCount()).append(" images, ")
                .append(metadata.typeCount()).append(" types\n\n");

        Map<String, List<Metadata.Type>> byAssembly = new LinkedHashMap<>();
        for (Metadata.Type type : metadata.types()) {
            String assembly = type.assembly.isEmpty() ? "(no assembly)" : type.assembly;
            byAssembly.computeIfAbsent(assembly, key -> new ArrayList<>()).add(type);
        }

        for (Map.Entry<String, List<Metadata.Type>> entry : byAssembly.entrySet()) {
            out.append("// ---------------------------------------------------------\n");
            out.append("// Assembly: ").append(entry.getKey())
                    .append(" (").append(entry.getValue().size()).append(" types)\n");
            out.append("// ---------------------------------------------------------\n\n");
            for (Metadata.Type type : entry.getValue()) {
                appendType(out, type);
            }
        }
        return out.toString();
    }

    private static void appendType(StringBuilder out, Metadata.Type type) {
        String space = type.namespace();
        if (!space.isEmpty()) out.append("namespace ").append(space).append(" {\n");
        String indent = space.isEmpty() ? "    " : "        ";

        out.append(indent).append(type.declaration())
                .append(" // ").append(type.fullName()).append('\n');
        out.append(indent).append("{\n");

        for (Metadata.Field field : type.fields()) {
            out.append(indent).append("    ").append(field.typeName).append(' ')
                    .append(field.name).append(';');
            if (field.offset >= 0) {
                out.append(" // +0x")
                        .append(Integer.toHexString(field.offset).toUpperCase(Locale.US));
            }
            out.append('\n');
        }

        if (!type.fields().isEmpty() && !type.methods().isEmpty()) out.append('\n');

        for (Metadata.Method method : type.methods()) {
            String signature = method.signature;
            if (method.name.equals(".ctor")) {
                signature = signature.replace("void .ctor(", type.name() + "(");
            } else if (method.name.equals(".cctor")) {
                signature = signature.replace("void .cctor(", type.name() + "(");
            }
            out.append(indent).append("    ").append(signature).append(';');
            if (method.address > 0) {
                out.append(" // RVA 0x")
                        .append(Long.toHexString(method.address).toUpperCase(Locale.US));
            } else {
                out.append(" // no code");
            }
            out.append('\n');
        }

        out.append(indent).append("}\n");
        if (!space.isEmpty()) out.append("}\n");
        out.append('\n');
    }
}
