package dev.droiddisasm.export;

import dev.droiddisasm.analysis.Library;
import dev.droiddisasm.il2cpp.Metadata;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes the loaded metadata as a C#-style API listing or a runtime-style
 * listing.
 *
 * <p>A runtime dumper walks live objects; this pass reads the same type, field,
 * and method tables straight from global-metadata.dat. It needs no running game
 * and gives stable output for the same build. A caller can restrict the dump to
 * one assembly image and cap the number of methods.
 */
public final class ApiDump {

    private ApiDump() {
    }

    public static String build(Library library) {
        return build(library, null, 0);
    }

    public static String build(Library library, String image, int maxMethods) {
        Metadata metadata = library.metadata();
        if (metadata == null) return "// No IL2CPP metadata is loaded.\n";

        StringBuilder out = new StringBuilder(1 << 20);
        appendHeader(out, library, metadata, image, "C# API dump");
        int[] remaining = budget(maxMethods);

        Map<String, List<Metadata.Type>> byAssembly = new LinkedHashMap<>();
        for (Metadata.Type type : metadata.types()) {
            if (!matches(type, image)) continue;
            String assembly = type.assembly.isEmpty() ? "(no assembly)" : type.assembly;
            byAssembly.computeIfAbsent(assembly, key -> new ArrayList<>()).add(type);
        }

        boolean first = true;
        for (Map.Entry<String, List<Metadata.Type>> entry : byAssembly.entrySet()) {
            if (remaining[0] <= 0) break;
            if (!first) out.append('\n');
            first = false;
            out.append("// ---------------------------------------------------------\n");
            out.append("// Assembly: ").append(entry.getKey())
                    .append(" (").append(entry.getValue().size()).append(" types)\n");
            out.append("// ---------------------------------------------------------\n\n");
            for (Metadata.Type type : entry.getValue()) {
                if (remaining[0] <= 0) break;
                appendType(out, type, remaining);
            }
        }
        return out.toString();
    }

    /**
     * One line per method, in the shape runtime dumpers produce:
     * {@code //0x1000 Game.Player::public void Update() { }}.
     */
    public static String buildRuntime(Library library, String image, int maxMethods) {
        Metadata metadata = library.metadata();
        if (metadata == null) return "// No IL2CPP metadata is loaded.\n";

        StringBuilder out = new StringBuilder(1 << 20);
        appendHeader(out, library, metadata, image, "runtime-style dump");
        int[] remaining = budget(maxMethods);

        for (Metadata.Type type : metadata.types()) {
            if (!matches(type, image)) continue;
            for (Metadata.Method method : type.methods()) {
                if (remaining[0] <= 0) return out.toString();
                remaining[0]--;
                String address = method.address > 0
                        ? "0x" + Long.toHexString(method.address).toUpperCase(Locale.US)
                        : "0x0";
                out.append("//").append(address).append(' ')
                        .append(type.name()).append("::")
                        .append(signatureOf(type, method)).append(" { }");
                if (method.address <= 0) out.append(" // no code");
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static void appendHeader(StringBuilder out, Library library,
                                     Metadata metadata, String image, String kind) {
        out.append("// DroidDisasm ").append(kind).append('\n');
        out.append("// library  : ").append(library.displayName()).append('\n');
        out.append("// arch     : ").append(library.architecture()).append('\n');
        out.append("// metadata : v").append(metadata.version)
                .append(", ").append(metadata.imageCount()).append(" images, ")
                .append(metadata.typeCount()).append(" types\n");
        out.append("// image    : ").append(image == null ? "All" : image).append("\n\n");
    }

    private static int[] budget(int maxMethods) {
        return new int[]{maxMethods > 0 ? maxMethods : Integer.MAX_VALUE};
    }

    private static boolean matches(Metadata.Type type, String image) {
        return image == null || image.equals(type.assembly);
    }

    private static void appendType(StringBuilder out, Metadata.Type type, int[] remaining) {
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
            if (remaining[0] <= 0) break;
            remaining[0]--;
            out.append(indent).append("    ").append(signatureOf(type, method)).append(';');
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

    /** Rewrites metadata ctors as C# constructors. */
    private static String signatureOf(Metadata.Type type, Metadata.Method method) {
        String signature = method.signature;
        if (method.name.equals(".ctor") || method.name.equals(".cctor")) {
            signature = signature.replace("void " + method.name + "(", type.name() + "(");
        }
        return signature;
    }
}
