package dev.droiddisasm.pkg;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Rebuilds a package after one or more entries inside it change.
 *
 * <p>The archive is read with its central directory intact, so every untouched
 * entry keeps its original compressed bytes and checksum. The changed entries
 * are replaced, stale first-generation signature files are dropped, and the
 * result is signed with the app's own key so the system installer accepts it.
 * The intermediate package lives in the cache directory, never in memory.
 */
public final class ApkBuilder {

    private ApkBuilder() {
    }

    /** Replaces one entry, signs the result, and writes it to the stream. */
    public static long rebuild(byte[] archive, String entry, byte[] content,
                               File cacheDir, OutputStream target)
            throws Exception {
        Map<String, byte[]> replacements = new HashMap<>(2);
        replacements.put(entry, content);
        return rebuild(archive, replacements, cacheDir, target);
    }

    /** Replaces every mapped entry, signs the result, and writes it out. */
    public static long rebuild(byte[] archive, Map<String, byte[]> replacements,
                               File cacheDir, OutputStream target)
            throws Exception {
        ZipArchive zip = ZipArchive.read(archive);
        for (Map.Entry<String, byte[]> change : replacements.entrySet()) {
            if (zip.entry(change.getKey()) == null) {
                throw new IOException("missing archive entry: " + change.getKey());
            }
        }
        Set<String> omit = new HashSet<>();
        for (ZipArchive.Entry entry : zip.entries()) {
            if (isFirstGenerationSignature(entry.name)) omit.add(entry.name);
        }

        File temp = File.createTempFile("droiddisasm-repack-", ".apk", cacheDir);
        try {
            zip.repack(replacements, omit, temp);
            return ApkSigner.sign(temp, target);
        } finally {
            if (temp.exists() && !temp.delete()) temp.deleteOnExit();
        }
    }

    /** True for the v1 signature files that stop matching after a rebuild. */
    public static boolean isFirstGenerationSignature(String name) {
        if (!name.startsWith("META-INF/")) return false;
        String upper = name.toUpperCase(Locale.US);
        return upper.equals("META-INF/MANIFEST.MF")
                || upper.endsWith(".SF")
                || upper.endsWith(".RSA")
                || upper.endsWith(".DSA")
                || upper.endsWith(".EC");
    }

    /** Picks the output name for a rebuilt package. */
    public static String outputName(String archiveName) {
        String base = archiveName == null ? "package.apk" : archiveName;
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        if (base.toLowerCase(Locale.US).endsWith(".apk")) {
            base = base.substring(0, base.length() - 4);
        }
        if (base.isEmpty()) base = "package";
        return base + "-patched.apk";
    }
}
