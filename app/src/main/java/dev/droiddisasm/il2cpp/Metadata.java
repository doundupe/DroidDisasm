package dev.droiddisasm.il2cpp;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Read-only reader for Unity's global-metadata.dat, versions 27 to 31.
 * Only the tables needed to describe assemblies, types, fields and methods
 * are decoded; method RVAs are filled in by the caller when the paired
 * libil2cpp.so is available.
 */
public final class Metadata {

    public static final int SANITY = 0xFAB11BAF;

    private static final int TABLE_COUNT = 22;
    private static final int TYPE_DEF_SIZE = 88;
    private static final int IMAGE_SIZE = 40;
    private static final int FIELD_DEF_SIZE = 12;
    private static final int PARAMETER_SIZE = 12;

    private final byte[] data;
    private final ByteBuffer buffer;
    private final int[] offset = new int[TABLE_COUNT];
    private final int[] size = new int[TABLE_COUNT];

    public final int version;
    private final Type[] types;
    private final String[] imageNames;

    public Metadata(byte[] bytes) {
        this.data = bytes;
        this.buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (bytes.length < 184) throw new IllegalArgumentException("metadata header is truncated");
        if (buffer.getInt(0) != SANITY) {
            throw new IllegalArgumentException("not global-metadata.dat (bad magic)");
        }
        version = buffer.getInt(4);
        if (version < 27 || version > 31) {
            throw new IllegalArgumentException("metadata version " + version
                    + " is not supported (27 to 31 only)");
        }
        for (int i = 0; i < TABLE_COUNT; i++) {
            offset[i] = buffer.getInt(8 + i * 8);
            size[i] = buffer.getInt(12 + i * 8);
            if (offset[i] < 0 || size[i] < 0
                    || (long) offset[i] + size[i] > bytes.length) {
                throw new IllegalArgumentException("metadata table " + i + " is out of range");
            }
        }

        int typeCount = size[19] / TYPE_DEF_SIZE;
        types = new Type[typeCount];
        for (int i = 0; i < typeCount; i++) types[i] = new Type(i);

        int imageCount = size[20] / IMAGE_SIZE;
        imageNames = new String[imageCount];
        for (int i = 0; i < imageCount; i++) {
            int base = offset[20] + i * IMAGE_SIZE;
            imageNames[i] = string(buffer.getInt(base));
            int start = buffer.getInt(base + 8);
            int count = buffer.getInt(base + 12);
            for (int t = start; t < start + count && t < typeCount; t++) {
                if (t >= 0) types[t].assembly = imageNames[i];
            }
        }
    }

    public int typeCount() {
        return types.length;
    }

    public Type type(int index) {
        return index >= 0 && index < types.length ? types[index] : null;
    }

    public List<Type> types() {
        List<Type> list = new ArrayList<>(types.length);
        Collections.addAll(list, types);
        return list;
    }

    public int imageCount() {
        return imageNames.length;
    }

    /** Total method slots across every type, without resolving signatures. */
    public int methodCount() {
        int total = 0;
        for (Type type : types) total += type.methodCount;
        return total;
    }

    /** Raw bytes, kept for persistence next to the library. */
    public byte[] bytes() {
        return data;
    }

    public String imageName(int index) {
        return index >= 0 && index < imageNames.length ? imageNames[index] : "";
    }

    public List<String> imageNames() {
        List<String> list = new ArrayList<>(imageNames.length);
        Collections.addAll(list, imageNames);
        return list;
    }

    /** Resolves a metadata type index to a display name, best effort. */
    public String typeName(int typeIndex) {
        if (typeIndex >= 0) {
            Type def = type(typeIndex);
            if (def != null) return pretty(def.fullName());
            return "type_" + typeIndex;
        }
        String primitive = primitive(-1 - typeIndex);
        if (primitive == null) primitive = primitive(-typeIndex);
        return primitive != null ? primitive : "?";
    }

    private static String primitive(int index) {
        switch (index) {
            case 1: return "void";
            case 2: return "bool";
            case 3: return "char";
            case 4: return "sbyte";
            case 5: return "byte";
            case 6: return "short";
            case 7: return "ushort";
            case 8: return "int";
            case 9: return "uint";
            case 10: return "long";
            case 11: return "ulong";
            case 12: return "float";
            case 13: return "double";
            case 14: return "string";
            case 22: return "TypedReference";
            case 24: return "IntPtr";
            case 25: return "UIntPtr";
            case 28: return "object";
            default: return null;
        }
    }

    private static String pretty(String name) {
        switch (name) {
            case "System.Void": return "void";
            case "System.Boolean": return "bool";
            case "System.Char": return "char";
            case "System.SByte": return "sbyte";
            case "System.Byte": return "byte";
            case "System.Int16": return "short";
            case "System.UInt16": return "ushort";
            case "System.Int32": return "int";
            case "System.UInt32": return "uint";
            case "System.Int64": return "long";
            case "System.UInt64": return "ulong";
            case "System.Single": return "float";
            case "System.Double": return "double";
            case "System.String": return "string";
            case "System.Object": return "object";
            default: return name;
        }
    }

    private String string(int index) {
        int base = offset[2];
        int length = size[2];
        if (index < 0 || index >= length) return "";
        int start = base + index;
        int end = start;
        int limit = base + length;
        while (end < limit && data[end] != 0) end++;
        return new String(data, start, end - start, StandardCharsets.UTF_8);
    }

    private int intAt(int position) {
        return buffer.getInt(position);
    }

    public final class Type {
        public final int index;
        public final int nameIndex;
        public final int namespaceIndex;
        public final int declaringTypeIndex;
        public final int parentIndex;
        public final int flags;
        private final int fieldStart;
        private final int methodStart;
        public final int fieldCount;
        public final int methodCount;
        public String assembly = "";
        private String fullName;
        private String declaration;
        private List<Field> fieldCache;
        private List<Method> methodCache;

        Type(int index) {
            this.index = index;
            int base = offset[19] + index * TYPE_DEF_SIZE;
            nameIndex = intAt(base);
            namespaceIndex = intAt(base + 4);
            declaringTypeIndex = intAt(base + 16);
            parentIndex = intAt(base + 20);
            flags = intAt(base + 28);
            fieldStart = intAt(base + 32);
            methodStart = intAt(base + 36);
            methodCount = buffer.getShort(base + 64) & 0xffff;
            fieldCount = buffer.getShort(base + 68) & 0xffff;
        }

        public String name() {
            return string(nameIndex);
        }

        public String namespace() {
            return string(namespaceIndex);
        }

        public String fullName() {
            if (fullName != null) return fullName;
            String simple = name();
            Type declaring = type(declaringTypeIndex);
            if (declaring != null && declaring != this) {
                fullName = declaring.fullName() + "." + simple;
            } else {
                String space = namespace();
                fullName = space.isEmpty() ? simple : space + "." + simple;
            }
            return fullName;
        }

        public String parentName() {
            Type parent = type(parentIndex);
            if (parent == null) return "";
            String name = parent.fullName();
            if (name.equals("System.Object") || name.equals("object")) return "";
            return name;
        }

        public String kind() {
            int bits = intAt(offset[19] + index * TYPE_DEF_SIZE + 80);
            if ((bits & 2) != 0) return "enum";
            if ((bits & 1) != 0) return "struct";
            if ((flags & 32) != 0) return "interface";
            return "class";
        }

        public String visibility() {
            return (flags & 7) == 0 ? "internal" : "public";
        }

        public String modifiers() {
            if (!kind().equals("class")) return "";
            if ((flags & 384) == 384) return " static";
            if ((flags & 128) != 0) return " abstract";
            if ((flags & 256) != 0) return " sealed";
            return "";
        }

        /** One-line C# declaration used by the class list. */
        public String declaration() {
            if (declaration != null) return declaration;
            String parent = parentName();
            declaration = visibility() + modifiers() + " " + kind() + " " + name()
                    + (parent.isEmpty() ? "" : " : " + pretty(parent));
            return declaration;
        }

        public List<Field> fields() {
            if (fieldCache != null) return fieldCache;
            List<Field> list = new ArrayList<>(fieldCount);
            for (int i = 0; i < fieldCount; i++) {
                int position = offset[11] + (fieldStart + i) * FIELD_DEF_SIZE;
                if (position < 0 || position + FIELD_DEF_SIZE > data.length) break;
                list.add(new Field(string(intAt(position)),
                        typeName(intAt(position + 4)), i));
            }
            fieldCache = list;
            return list;
        }

        public List<Method> methods() {
            if (methodCache != null) return methodCache;
            List<Method> list = new ArrayList<>(methodCount);
            int stride = version >= 31 ? 36 : 32;
            int extra = version >= 31 ? 4 : 0;
            for (int i = 0; i < methodCount; i++) {
                int position = offset[5] + (methodStart + i) * stride;
                if (position < 0 || position + stride > data.length) break;
                String name = string(intAt(position));
                int returnTypeIndex = intAt(position + 8);
                int parameterStart = intAt(position + 12 + extra);
                int parameterCount = buffer.getShort(position + 30 + extra) & 0xffff;
                int methodFlags = buffer.getShort(position + 24 + extra) & 0xffff;
                int token = intAt(position + 20 + extra);
                List<String> parameters = new ArrayList<>(parameterCount);
                List<String> parameterNames = new ArrayList<>(parameterCount);
                for (int p = 0; p < parameterCount; p++) {
                    int at = offset[10] + (parameterStart + p) * PARAMETER_SIZE;
                    if (at < 0 || at + PARAMETER_SIZE > data.length) break;
                    parameters.add(typeName(intAt(at + 8)));
                    String parameterName = string(intAt(at));
                    parameterNames.add(parameterName.isEmpty()
                            ? "arg" + p : parameterName);
                }
                String signature = accessText(methodFlags);
                if ((methodFlags & 16) != 0) signature += " static";
                if ((methodFlags & 1024) != 0) signature += " abstract";
                else if ((methodFlags & 64) != 0) signature += " virtual";
                signature += " " + typeName(returnTypeIndex) + " " + name + "(";
                for (int p = 0; p < parameters.size(); p++) {
                    if (p > 0) signature += ", ";
                    signature += parameters.get(p);
                }
                signature += ")";
                list.add(new Method(name, typeName(returnTypeIndex), signature, token,
                        (methodFlags & 16) != 0, parameters, parameterNames));
            }
            methodCache = list;
            return list;
        }
    }

    private static String accessText(int flags) {
        switch (flags & 7) {
            case 1: return "private";
            case 3: return "internal";
            case 4: return "protected";
            case 5: return "protected internal";
            case 6: return "public";
            default: return "private";
        }
    }

    public static final class Field {
        public final String name;
        public final String typeName;
        public final int index;
        public int offset = -1;

        Field(String name, String typeName, int index) {
            this.name = name;
            this.typeName = typeName;
            this.index = index;
        }
    }

    public static final class Method {
        public final String name;
        public final String returnType;
        public final String signature;
        public final int token;
        public final boolean isStatic;
        public final List<String> parameterTypes;
        public final List<String> parameterNames;
        public long address = -1;

        Method(String name, String returnType, String signature, int token, boolean isStatic,
               List<String> parameterTypes, List<String> parameterNames) {
            this.name = name;
            this.returnType = returnType;
            this.signature = signature;
            this.token = token;
            this.isStatic = isStatic;
            this.parameterTypes = Collections.unmodifiableList(parameterTypes);
            this.parameterNames = Collections.unmodifiableList(parameterNames);
        }
    }
}
