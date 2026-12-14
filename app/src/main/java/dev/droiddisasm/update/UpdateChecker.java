package dev.droiddisasm.update;

import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Reads the latest published release.
 *
 * <p>The only network request the app makes: one GET against the project's
 * public release feed. Nothing about the library or the device is sent.
 */
public final class UpdateChecker {

    public static final String ENDPOINT =
            "https://api.github.com/repos/mdtawhidislamtg/DroidDisasm/releases/latest";

    public interface Callback {
        /**
         * @param release the published release, or null when the lookup failed
         * @param error   a short reason when {@code release} is null
         */
        void onFinished(ReleaseInfo release, String error);
    }

    private static final int TIMEOUT_MS = 10_000;
    private static final int MAX_BODY = 1 << 20;

    private final String currentVersion;
    private final Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;

    public UpdateChecker(String currentVersion, Callback callback) {
        this.currentVersion = currentVersion;
        this.callback = callback;
    }

    public void start() {
        Thread worker = new Thread(this::work, "update-check");
        worker.setDaemon(true);
        worker.start();
    }

    public void cancel() {
        cancelled = true;
    }

    private void work() {
        ReleaseInfo release = null;
        String error = null;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "DroidDisasm/" + currentVersion);
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            release = ReleaseInfo.fromJson(read(connection.getInputStream()));
        } catch (Exception failure) {
            String message = failure.getMessage();
            error = message == null || message.isEmpty()
                    ? failure.getClass().getSimpleName() : message;
        } finally {
            if (connection != null) connection.disconnect();
        }

        ReleaseInfo result = release;
        String reason = error;
        main.post(() -> {
            if (!cancelled) callback.onFinished(result, reason);
        });
    }

    private static String read(InputStream stream) throws IOException {
        try (InputStream input = stream;
             ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(chunk)) > 0) {
                total += count;
                if (total > MAX_BODY) throw new IOException("response too large");
                buffer.write(chunk, 0, count);
            }
            return buffer.toString(StandardCharsets.UTF_8.name());
        }
    }
}
