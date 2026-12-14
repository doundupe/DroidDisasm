package dev.droiddisasm.update;

/** Turns release-note Markdown into plain, reflowed text. */
public final class ReleaseNotes {

    private ReleaseNotes() {
    }

    public static String plain(String markdown) {
        if (markdown == null) return "";
        StringBuilder out = new StringBuilder(markdown.length());
        StringBuilder paragraph = new StringBuilder();
        boolean inFence = false;

        for (String raw : markdown.replace("\r\n", "\n").split("\n", -1)) {
            String line = raw.trim();
            if (line.startsWith("```")) {
                flush(out, paragraph);
                inFence = !inFence;
                continue;
            }
            if (inFence) {
                out.append(line).append('\n');
                continue;
            }
            if (line.isEmpty()) {
                flush(out, paragraph);
                continue;
            }
            for (int i = 0; i < line.length() && line.charAt(i) == '#'; i++) {
                if (i + 1 < line.length() && line.charAt(i + 1) == ' ') {
                    line = line.substring(i + 2);
                    break;
                }
            }
            boolean bullet = line.startsWith("- ") || line.startsWith("* ")
                    || line.startsWith("+ ");
            if (bullet) {
                flush(out, paragraph);
                out.append("• ").append(clean(line.substring(2))).append('\n');
                continue;
            }
            if (paragraph.length() > 0) paragraph.append(' ');
            paragraph.append(clean(line));
        }
        flush(out, paragraph);
        return out.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    private static void flush(StringBuilder out, StringBuilder paragraph) {
        if (paragraph.length() == 0) return;
        out.append(paragraph).append("\n\n");
        paragraph.setLength(0);
    }

    private static String clean(String text) {
        return text.replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replaceAll("!\\[[^]]*]\\([^)]*\\)", "")
                .replaceAll("\\[([^]]*)]\\([^)]*\\)", "$1")
                .replaceAll("(?<![\\p{L}\\d])\\*([^*]+)\\*(?![\\p{L}\\d])", "$1");
    }
}
