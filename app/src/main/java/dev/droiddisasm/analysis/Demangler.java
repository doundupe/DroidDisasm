package dev.droiddisasm.analysis;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads Itanium C++ ABI symbol names.
 *
 * <p>Only the mangling grammar that appears in Android native libraries is
 * handled: nested names, substitutions, builtin types, pointers, references,
 * qualifiers, templates, operators, constructors and destructors. Anything
 * outside that subset is returned unchanged, so an unfamiliar name is always
 * shown as it appears in the symbol table.
 */
public final class Demangler {

    private final String source;
    private int index;
    private final List<String> substitutions = new ArrayList<>();

    private Demangler(String source) {
        this.source = source;
    }

    /** Returns a readable name, or the original text when it is not mangled. */
    public static String demangle(String name) {
        if (name == null || name.length() < 3) return name;
        String body;
        if (name.startsWith("__Z")) {
            body = name.substring(3);
        } else if (name.startsWith("_Z")) {
            body = name.substring(2);
        } else {
            return name;
        }
        try {
            Demangler reader = new Demangler(body);
            String result = reader.readEncoding();
            if (result == null || result.isEmpty() || reader.index < body.length()) {
                return name;
            }
            return result;
        } catch (RuntimeException error) {
            return name;
        }
    }

    /** Name suitable for a listing: demangled when possible. */
    public static String display(String name) {
        String result = demangle(name);
        return result == null || result.isEmpty() ? name : result;
    }

    private String readEncoding() {
        if (peek() == 'T') {
            index++;
            char kind = next();
            String type = readType();
            if (type == null) return null;
            switch (kind) {
                case 'V':
                    return "vtable for " + type;
                case 'T':
                    return "typeinfo for " + type;
                case 'S':
                    return "typeinfo name for " + type;
                case 'I':
                    return "typeinfo structure for " + type;
                case 'A':
                    return "template parameter object for " + type;
                case 'H':
                    return "transaction copy for " + type;
                default:
                    return null;
            }
        }
        if (peek() == 'G') {
            // Guard variables: _ZGV...
            index++;
            if (peek() == 'V') {
                index++;
                String name = readName();
                return name == null ? null : "guard variable for " + name;
            }
            return null;
        }
        return readName();
    }

    // ------------------------------------------------------------------ names

    private String readName() {
        String base;
        if (peek() == 'N') {
            base = readNestedName();
        } else if (peek() == 'S') {
            String scope = readSubstitution();
            if (scope == null) return null;
            if (peek() >= '0' && peek() <= '9') {
                String part = readSourceName();
                base = part == null ? scope : scope + "::" + part;
            } else {
                base = scope;
            }
        } else {
            base = readUnqualifiedName();
        }
        if (base == null) return null;
        boolean templated = false;
        if (peek() == 'I') {
            base = base + readTemplateArguments();
            templated = true;
        }
        // A template function encodes its return type before the parameters.
        if (templated) readType();
        // Function parameters, if any.
        if (index < source.length() && peek() != 'E' && peek() != '.') {
            String params = readParameterList();
            if (params != null) base = base + params;
        }
        return base;
    }

    private String readNestedName() {
        index++; // N
        StringBuilder out = new StringBuilder();
        int guard = 0;
        while (index < source.length() && peek() != 'E' && guard++ < 256) {
            // CV qualifiers and ref-qualifiers can prefix a nested name.
            while (peek() == 'K' || peek() == 'V' || peek() == 'r'
                    || peek() == 'R' || peek() == 'O') {
                index++;
            }
            if (peek() == 'B') {
                // ABI tag: B <source-name>, allowed once before the closing E.
                index++;
                readSourceName();
                continue;
            }
            String part = readUnqualifiedName();
            if (part == null) return null;
            if (peek() == 'I') part = part + readTemplateArguments();
            if (out.length() > 0) out.append("::");
            out.append(part);
            remember(part);
        }
        if (peek() != 'E') return null;
        index++;
        return out.toString();
    }

    private String readUnqualifiedName() {
        char first = peek();
        if (first >= '0' && first <= '9') {
            return readSourceName();
        }
        if (first == 'S') {
            String scope = readSubstitution();
            if (scope == null) return null;
            if (peek() >= '0' && peek() <= '9') {
                String part = readSourceName();
                if (part == null) return scope;
                remember(scope);
                return scope + "::" + part;
            }
            return scope;
        }
        if (first == 'C' || first == 'D') {
            index++;
            char kind = peek();
            if (kind >= '0' && kind <= '9') {
                index++;
                String owner = substitutions.isEmpty()
                        ? "" : unqualified(substitutions.get(substitutions.size() - 1));
                if (first == 'C') return owner;
                return "~" + owner;
            }
            return null;
        }
        if (first == 'U') {
            // Unnamed types: Ut, Ut0_ and friends. Render a stable placeholder.
            index++;
            if (peek() == 't') {
                index++;
                int digits = readNumber();
                String suffix = digits > 0 ? String.valueOf(digits) : "";
                return "{unnamed type" + (suffix.isEmpty() ? "" : " #" + suffix) + "}";
            }
            return null;
        }
        if (first == 'L') {
            index++;
            return readSourceName();
        }
        String op = operatorName();
        if (op != null) return op;
        return null;
    }

    private String readSourceName() {
        int length = readNumber();
        if (length <= 0 || index + length > source.length()) return null;
        String name = source.substring(index, index + length);
        index += length;
        return name;
    }

    private String readTemplateArguments() {
        index++; // I
        List<String> args = new ArrayList<>();
        int guard = 0;
        while (index < source.length() && peek() != 'E' && guard++ < 128) {
            String arg = readTemplateArgument();
            if (arg == null) break;
            args.add(arg);
        }
        if (peek() == 'E') index++;
        if (args.isEmpty()) return "<>";
        StringBuilder out = new StringBuilder("<");
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) out.append(", ");
            out.append(args.get(i));
        }
        return out.append('>').toString();
    }

    private String readTemplateArgument() {
        char c = peek();
        if (c == 'J') {
            index++;
            List<String> pack = new ArrayList<>();
            while (index < source.length() && peek() != 'E') {
                String item = readTemplateArgument();
                if (item == null) break;
                pack.add(item);
            }
            if (peek() == 'E') index++;
            return String.join(", ", pack);
        }
        if (c == 'L') {
            index++;
            String type = readType();
            if (type == null) return null;
            String value = readLiteralValue();
            // Zero marks an empty literal in some encodings.
            if (value == null || value.isEmpty()) {
                if (peek() == 'E') index++;
                return type;
            }
            if (peek() == 'E') index++;
            return value + ((type.equals("bool") || type.equals("char")
                    || type.equals("int")) ? "" : "");
        }
        if (c == 'X') {
            index++;
            String expression = readExpression();
            if (peek() == 'E') index++;
            return expression == null ? "..." : expression;
        }
        if (c == 'T' || c == 'I') {
            // Template parameter or template argument.
            index++;
            return "T";
        }
        return readType();
    }

    private String readLiteralValue() {
        boolean negative = false;
        if (peek() == 'n') {
            negative = true;
            index++;
        }
        int start = index;
        while (index < source.length() && peek() >= '0' && peek() <= '9') index++;
        if (index == start) return null;
        String digits = source.substring(start, index);
        return negative ? "-" + digits : digits;
    }

    private String readExpression() {
        char c = peek();
        if (c == 'L') {
            index++;
            String type = readType();
            String value = readLiteralValue();
            if (peek() == 'E') index++;
            return value == null ? "0" : value;
        }
        if (c >= '0' && c <= '9') return readSourceName();
        index++;
        return String.valueOf(c);
    }

    private String readParameterList() {
        List<String> params = new ArrayList<>();
        int guard = 0;
        while (index < source.length() && peek() != 'E' && peek() != '.' && guard++ < 128) {
            String type = readType();
            if (type == null) break;
            params.add(type);
        }
        StringBuilder out = new StringBuilder("(");
        for (int i = 0; i < params.size(); i++) {
            if (i > 0) out.append(", ");
            out.append(params.get(i));
        }
        return out.append(')').toString();
    }

    // ------------------------------------------------------------------ types

    private String readType() {
        if (index >= source.length()) return null;
        char c = peek();
        switch (c) {
            case 'P': {
                index++;
                String inner = readType();
                return inner == null ? null : inner + "*";
            }
            case 'R': {
                index++;
                String inner = readType();
                return inner == null ? null : inner + "&";
            }
            case 'O': {
                index++;
                String inner = readType();
                return inner == null ? null : inner + "&&";
            }
            case 'K': {
                index++;
                String inner = readType();
                return inner == null ? null : inner + " const";
            }
            case 'V': {
                index++;
                String inner = readType();
                return inner == null ? null : inner + " volatile";
            }
            case 'r': {
                index++;
                String inner = readType();
                return inner == null ? null : inner + " restrict";
            }
            case 'A': {
                index++;
                int count = readNumber();
                if (peek() == '_') index++;
                String inner = readType();
                if (inner == null) return null;
                return inner + "[" + (count > 0 ? count : "") + "]";
            }
            case 'M': {
                index++;
                String owner = readType();
                String member = readType();
                if (owner == null || member == null) return null;
                return member + " " + owner + "::*";
            }
            case 'F': {
                index++;
                String signature = readFunctionType();
                return signature;
            }
            case 'S': {
                String scope = readSubstitution();
                if (scope != null && peek() == 'I') scope = scope + readTemplateArguments();
                return scope;
            }
            case 'T': {
                index++;
                int number = readNumber();
                if (peek() == '_') index++;
                return number >= 0 ? "T" + number : "T";
            }
            case 'D': {
                index++;
                if (peek() == 't') {
                    index++;
                    return "decltype(auto)";
                }
                return "D";
            }
            case 'N': {
                String named = readNestedName();
                if (named != null && peek() == 'I') {
                    named = named + readTemplateArguments();
                }
                return named;
            }
            case 'Z': {
                index++;
                String inner = readType();
                return inner == null ? null : inner + "...";
            }
            default:
                break;
        }
        if (c >= '0' && c <= '9') {
            String named = readSourceName();
            if (peek() == 'I') named = named + readTemplateArguments();
            return named;
        }
        String builtin = builtinType(c);
        if (builtin != null) {
            index++;
            return builtin;
        }
        return null;
    }

    private String readFunctionType() {
        String returnType = readType();
        if (returnType == null) return null;
        List<String> params = new ArrayList<>();
        while (index < source.length() && peek() != 'E') {
            String param = readType();
            if (param == null) break;
            params.add(param);
        }
        if (peek() == 'E') index++;
        StringBuilder out = new StringBuilder(returnType).append(" (");
        for (int i = 0; i < params.size(); i++) {
            if (i > 0) out.append(", ");
            out.append(params.get(i));
        }
        return out.append(')').toString();
    }

    private String readSubstitution() {
        index++; // S
        if (index >= source.length()) return null;
        switch (peek()) {
            case 't': index++; return "std";
            case 'a': index++; return "std::allocator";
            case 'b': index++; return "std::basic_string";
            case 's': index++; return "std::string";
            case 'i': index++; return "std::istream";
            case 'o': index++; return "std::ostream";
            case 'd': index++; return "std::iostream";
            default: break;
        }
        int value = 0;
        boolean digits = false;
        while (index < source.length()) {
            char c = peek();
            int digit = base36(c);
            if (digit < 0) break;
            value = value * 36 + digit;
            digits = true;
            index++;
        }
        if (peek() != '_') return null;
        index++;
        int slot = digits ? value + 1 : 0;
        if (slot < 0 || slot >= substitutions.size()) return "auto";
        return substitutions.get(slot);
    }

    private String builtinType(char c) {
        switch (c) {
            case 'v': return "void";
            case 'w': return "wchar_t";
            case 'b': return "bool";
            case 'c': return "char";
            case 'a': return "signed char";
            case 'h': return "unsigned char";
            case 's': return "short";
            case 't': return "unsigned short";
            case 'i': return "int";
            case 'j': return "unsigned int";
            case 'l': return "long";
            case 'm': return "unsigned long";
            case 'x': return "long long";
            case 'y': return "unsigned long long";
            case 'n': return "__int128";
            case 'o': return "unsigned __int128";
            case 'f': return "float";
            case 'd': return "double";
            case 'e': return "long double";
            case 'g': return "__float128";
            case 'z': return "...";
            default: return null;
        }
    }

    // --------------------------------------------------------------- operators

    private String operatorName() {
        if (index + 1 >= source.length()) return null;
        String code = source.substring(index, index + 2);
        String name;
        switch (code) {
            case "nw": name = "operator new"; break;
            case "na": name = "operator new[]"; break;
            case "dl": name = "operator delete"; break;
            case "da": name = "operator delete[]"; break;
            case "ps": name = "operator+"; break;
            case "ng": name = "operator-"; break;
            case "ad": name = "operator&"; break;
            case "de": name = "operator*"; break;
            case "co": name = "operator~"; break;
            case "pl": name = "operator+"; break;
            case "mi": name = "operator-"; break;
            case "ml": name = "operator*"; break;
            case "dv": name = "operator/"; break;
            case "rm": name = "operator%"; break;
            case "an": name = "operator&"; break;
            case "or": name = "operator|"; break;
            case "eo": name = "operator^"; break;
            case "aS": name = "operator="; break;
            case "pL": name = "operator+="; break;
            case "mI": name = "operator-="; break;
            case "mL": name = "operator*="; break;
            case "dV": name = "operator/="; break;
            case "rM": name = "operator%="; break;
            case "aN": name = "operator&="; break;
            case "oR": name = "operator|="; break;
            case "eO": name = "operator^="; break;
            case "ls": name = "operator<<"; break;
            case "rs": name = "operator>>"; break;
            case "lS": name = "operator<<="; break;
            case "rS": name = "operator>>="; break;
            case "eq": name = "operator=="; break;
            case "ne": name = "operator!="; break;
            case "lt": name = "operator<"; break;
            case "gt": name = "operator>"; break;
            case "le": name = "operator<="; break;
            case "ge": name = "operator>="; break;
            case "ss": name = "operator<=>"; break;
            case "nt": name = "operator!"; break;
            case "aa": name = "operator&&"; break;
            case "oo": name = "operator||"; break;
            case "pp": name = "operator++"; break;
            case "mm": name = "operator--"; break;
            case "cm": name = "operator,"; break;
            case "pm": name = "operator->*"; break;
            case "pt": name = "operator->"; break;
            case "cl": name = "operator()"; break;
            case "ix": name = "operator[]"; break;
            case "qu": name = "operator?"; break;
            case "aw": name = "operator co_await"; break;
            case "cv": name = "operator"; break;
            default: return null;
        }
        index += 2;
        return name;
    }

    // ----------------------------------------------------------------- helpers

    private void remember(String part) {
        if (part == null || part.isEmpty()) return;
        // The ABI reuses an existing entry instead of adding a duplicate.
        for (int i = 0; i < substitutions.size(); i++) {
            if (substitutions.get(i).equals(part)) return;
        }
        substitutions.add(part);
    }

    /** Class name without its enclosing scopes or template arguments. */
    private static String unqualified(String qualified) {
        int cut = qualified.lastIndexOf("::");
        String tail = cut >= 0 ? qualified.substring(cut + 2) : qualified;
        int args = tail.indexOf('<');
        return args > 0 ? tail.substring(0, args) : tail;
    }

    private char peek() {
        return index < source.length() ? source.charAt(index) : '\0';
    }

    private char next() {
        return index < source.length() ? source.charAt(index++) : '\0';
    }

    private int readNumber() {
        int start = index;
        int value = 0;
        while (index < source.length() && source.charAt(index) >= '0'
                && source.charAt(index) <= '9') {
            value = value * 10 + (source.charAt(index) - '0');
            index++;
        }
        if (index == start) return -1;
        return value;
    }

    private static int base36(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'z') return c - 'a' + 10;
        if (c >= 'A' && c <= 'Z') return c - 'A' + 10;
        return -1;
    }
}
