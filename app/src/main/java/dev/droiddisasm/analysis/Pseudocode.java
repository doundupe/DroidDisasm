package dev.droiddisasm.analysis;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Light pseudo-C rendering of one ARM64 function. */
public final class Pseudocode {

    private static final Pattern REGISTER = Pattern.compile("\\b([xw][0-9]+|sp|lr|fp|xzr|wzr)\\b");
    private static final Pattern OFFSET = Pattern.compile("\\[([a-z0-9]+)(?:, #(-?0x[0-9a-f]+))?\\]");

    private Pseudocode() {
    }

    public static String generate(Library library, Function function) {
        List<Instruction> instructions = library.disassembler()
                .decode(function.start, 4000, function.thumb);
        StringBuilder out = new StringBuilder(instructions.size() * 40 + 128);
        String name = sanitize(library.nameOf(function));
        out.append("// ").append(library.nameOf(function)).append('\n');
        out.append("// ").append(String.format(Locale.US, "%08X", function.start))
                .append(" .. ").append(String.format(Locale.US, "%08X", function.end))
                .append(" (").append(function.size()).append(" bytes)\n\n");
        out.append("void ").append(name).append("(void)\n{\n");

        Set<Long> labels = new HashSet<>();
        for (Instruction instruction : instructions) {
            long target = instruction.branchTarget;
            if (target >= function.start && target < function.end
                    && instruction.branch) {
                labels.add(target);
            }
        }

        if (library.isArm64()) {
            for (Instruction instruction : instructions) {
                if (labels.contains(instruction.address)) {
                    out.append("loc_").append(Long.toHexString(instruction.address)
                            .toUpperCase(Locale.US)).append(":\n");
                }
                out.append("    ").append(statement(instruction)).append('\n');
            }
        } else {
            out.append("    // ARM32 bodies are shown in the disassembly view.\n");
        }
        out.append("}\n");
        return out.toString();
    }

    private static String statement(Instruction instruction) {
        String mnemonic = instruction.mnemonic;
        String operands = instruction.operands;
        String label = "loc_" + Long.toHexString(instruction.branchTarget)
                .toUpperCase(Locale.US);

        switch (mnemonic) {
            case "ret":
                return "return;";
            case "b":
                return instruction.branchTarget >= 0 ? "goto " + label + ";" : "goto *;";
            case "bl":
                return callTarget(instruction) + "();";
            case "blr":
                return "((void (*)(void))" + firstRegister(operands) + ")();";
            case "cbz":
            case "cbnz": {
                String register = firstRegister(operands);
                String test = mnemonic.equals("cbz") ? "== 0" : "!= 0";
                return "if (" + register + " " + test + ") goto " + label + ";";
            }
            case "tbz":
            case "tbnz": {
                String register = firstRegister(operands);
                String bit = firstImmediate(operands);
                String test = mnemonic.equals("tbz") ? "== 0" : "!= 0";
                return "if (((" + register + " >> " + bit + ") & 1) " + test
                        + ") goto " + label + ";";
            }
            case "mov":
            case "movz":
            case "movn":
                return assignment(operands, source(operands));
            case "add":
            case "sub":
            case "and":
            case "orr":
            case "eor":
            case "lsl":
            case "lsr":
            case "asr":
                return binary(mnemonic, operands);
            case "ldr":
            case "ldur":
            case "ldrb":
            case "ldrh":
            case "ldrsb":
            case "ldrsh":
            case "ldrsw":
                return load(operands);
            case "str":
            case "stur":
            case "strb":
            case "strh":
                return store(operands);
            case "ldp":
                return pairLoad(operands);
            case "stp":
                return pairStore(operands);
            case "adrp":
            case "adr":
                return assignment(firstRegister(operands), firstImmediate(operands));
            case "nop":
                return ";";
            case "svc":
                return "syscall(" + firstImmediate(operands) + ");";
            default:
                if (mnemonic.startsWith("b.")) {
                    return "if (/* " + mnemonic.substring(2) + " */) goto " + label + ";";
                }
                return "// " + instruction.text();
        }
    }

    private static String callTarget(Instruction instruction) {
        long target = instruction.branchTarget;
        if (target >= 0) {
            return "sub_" + Long.toHexString(target).toUpperCase(Locale.US);
        }
        return "unknown_call";
    }

    private static String assignment(String left, String right) {
        String destination = firstRegister(left);
        if (destination.isEmpty()) return "// assignment";
        return destination + " = " + right + ";";
    }

    private static String binary(String mnemonic, String operands) {
        String[] parts = operands.split(",");
        if (parts.length < 2) return "// " + mnemonic + " " + operands;
        String destination = parts[0].trim();
        String left = parts[1].trim();
        String operator;
        switch (mnemonic) {
            case "add":
                operator = "+";
                break;
            case "sub":
                operator = "-";
                break;
            case "and":
                operator = "&";
                break;
            case "orr":
                operator = "|";
                break;
            case "eor":
                operator = "^";
                break;
            case "lsl":
                operator = "<<";
                break;
            case "lsr":
                operator = ">>";
                break;
            default:
                operator = ">>";
                break;
        }
        String right = parts.length > 2 ? parts[2].trim() : "0";
        return destination + " = " + left + " " + operator + " " + right + ";";
    }

    private static String load(String operands) {
        String[] parts = operands.split(",");
        if (parts.length < 2) return "// ldr " + operands;
        Matcher matcher = OFFSET.matcher(operands);
        if (!matcher.find()) return "// ldr " + operands;
        String base = matcher.group(1);
        String offset = matcher.group(2) == null ? "0" : matcher.group(2);
        return parts[0].trim() + " = *(" + typeFor(parts[0].trim()) + " *)("
                + base + " + " + offset + ");";
    }

    private static String store(String operands) {
        String[] parts = operands.split(",");
        if (parts.length < 2) return "// str " + operands;
        Matcher matcher = OFFSET.matcher(operands);
        if (!matcher.find()) return "// str " + operands;
        String base = matcher.group(1);
        String offset = matcher.group(2) == null ? "0" : matcher.group(2);
        return "*(" + typeFor(parts[0].trim()) + " *)(" + base + " + " + offset
                + ") = " + parts[0].trim() + ";";
    }

    private static String pairLoad(String operands) {
        String[] parts = operands.split(",");
        if (parts.length < 3) return "// ldp " + operands;
        Matcher matcher = OFFSET.matcher(operands);
        String base = "sp";
        String offset = "0";
        if (matcher.find()) {
            base = matcher.group(1);
            if (matcher.group(2) != null) offset = matcher.group(2);
        }
        return parts[0].trim() + " = *(" + typeFor(parts[0].trim()) + " *)(" + base
                + " + " + offset + ");\n    " + parts[1].trim() + " = *("
                + typeFor(parts[1].trim()) + " *)(" + base + " + " + offset + " + 8);";
    }

    private static String pairStore(String operands) {
        String[] parts = operands.split(",");
        if (parts.length < 3) return "// stp " + operands;
        Matcher matcher = OFFSET.matcher(operands);
        String base = "sp";
        String offset = "0";
        if (matcher.find()) {
            base = matcher.group(1);
            if (matcher.group(2) != null) offset = matcher.group(2);
        }
        return "*(" + typeFor(parts[0].trim()) + " *)(" + base + " + " + offset
                + ") = " + parts[0].trim() + ";\n    *(" + typeFor(parts[1].trim())
                + " *)(" + base + " + " + offset + " + 8) = " + parts[1].trim() + ";";
    }

    private static String source(String operands) {
        int comma = operands.indexOf(',');
        return comma < 0 ? "0" : operands.substring(comma + 1).trim();
    }

    private static String firstRegister(String operands) {
        Matcher matcher = REGISTER.matcher(operands);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String firstImmediate(String operands) {
        Matcher matcher = Pattern.compile("#?(0x[0-9a-fA-F]+|[0-9]+)").matcher(operands);
        return matcher.find() ? matcher.group(1) : "0";
    }

    private static String typeFor(String register) {
        if (register.startsWith("w")) return "uint32_t";
        if (register.startsWith("x") || register.equals("sp")) return "uint64_t";
        return "uint64_t";
    }

    private static String sanitize(String name) {
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            out.append(Character.isLetterOrDigit(c) || c == '_' ? c : '_');
        }
        return out.toString();
    }
}
