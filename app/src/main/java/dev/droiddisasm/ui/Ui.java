package dev.droiddisasm.ui;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import androidx.core.content.ContextCompat;

import dev.droiddisasm.R;
import dev.droiddisasm.analysis.Function;
import dev.droiddisasm.analysis.Instruction;
import dev.droiddisasm.analysis.Library;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared line formatting for the browser lists. */
public final class Ui {

    private static final Pattern NUMBER = Pattern.compile("#[+-]?0x[0-9a-fA-F]+|\\b0x[0-9a-fA-F]+");
    private static final Pattern LOCAL_NAME = Pattern.compile("\\b(?:sub|loc|off)_[0-9A-Fa-f]+");

    private Ui() {
    }

    public static String address(long address) {
        if (address > 0xffffffffL) return String.format(Locale.US, "%016X", address);
        return String.format(Locale.US, "%08X", address);
    }

    public static String shortAddress(long address) {
        return String.format(Locale.US, "%X", address);
    }

    public static CharSequence disassembly(Context context, Library library, Function function,
                                           Instruction instruction) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        append(text, address(instruction.address), color(context, R.color.ab_address));
        text.append("  ");
        append(text, pad(instruction.mnemonic, 7), color(context, R.color.ab_mnemonic));
        text.append(' ');

        String operands = instruction.operands;
        long target = instruction.branchTarget;
        String inlineName = null;
        if (target >= 0) {
            Function destination = library.functionStartingAt(target);
            if (destination != null) {
                inlineName = library.nameOf(destination);
            } else if (function != null && target >= function.start && target < function.end) {
                inlineName = "loc_" + shortAddress(target);
            }
        }
        if (inlineName != null) {
            int match = operands.indexOf("#0x");
            if (match >= 0) {
                int end = match + 3;
                while (end < operands.length() && isHex(operands.charAt(end))) end++;
                operands = operands.substring(0, match) + inlineName + operands.substring(end);
            }
        }

        int base = text.length();
        append(text, operands, color(context, R.color.ab_register));
        Matcher numbers = NUMBER.matcher(operands);
        while (numbers.find()) {
            text.setSpan(new ForegroundColorSpan(color(context, R.color.ab_number)),
                    base + numbers.start(), base + numbers.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        Matcher names = LOCAL_NAME.matcher(operands);
        while (names.find()) {
            String value = names.group();
            int spanColor = value.startsWith("loc_")
                    ? R.color.ab_address : R.color.ab_name;
            text.setSpan(new ForegroundColorSpan(color(context, spanColor)),
                    base + names.start(), base + names.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        String comment = library.commentAt(instruction.address);
        if (comment != null) {
            append(text, "  ; " + comment, color(context, R.color.ab_comment));
        }
        return text;
    }

    public static CharSequence hexRow(Context context, byte[] data, long offset, int perRow) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        append(text, String.format(Locale.US, "%08X", offset), color(context, R.color.ab_address));
        text.append("  ");

        StringBuilder ascii = new StringBuilder(perRow);
        for (int i = 0; i < perRow; i++) {
            int index = (int) (offset + i);
            if (index < data.length) {
                int value = data[index] & 0xff;
                append(text, String.format(Locale.US, "%02X ", value),
                        color(context, R.color.ab_text));
                ascii.append(value >= 0x20 && value < 0x7f ? (char) value : '.');
            } else {
                text.append("   ");
                ascii.append(' ');
            }
        }
        text.append(' ');
        append(text, ascii.toString(), color(context, R.color.ab_string));
        return text;
    }

    public static void append(SpannableStringBuilder text, String value, int color) {
        int start = text.length();
        text.append(value);
        text.setSpan(new ForegroundColorSpan(color), start, text.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    public static int color(Context context, int id) {
        return ContextCompat.getColor(context, id);
    }

    public static String pad(String value, int width) {
        if (value.length() >= width) return value;
        StringBuilder padded = new StringBuilder(width);
        padded.append(value);
        while (padded.length() < width) padded.append(' ');
        return padded.toString();
    }

    public static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '"':
                    out.append("\\\"");
                    break;
                default:
                    out.append(c);
            }
        }
        if (out.length() > 300) return out.substring(0, 300) + "…";
        return out.toString();
    }

    private static boolean isHex(char value) {
        return value >= '0' && value <= '9'
                || value >= 'a' && value <= 'f'
                || value >= 'A' && value <= 'F';
    }
}
