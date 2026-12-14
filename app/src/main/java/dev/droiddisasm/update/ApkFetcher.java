package dev.droiddisasm.update;

import android.app.DownloadManager;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import java.io.File;

/**
 * Pulls a release APK into the app's private downloads folder.
 *
 * <p>The system download manager does the transfer, so progress keeps running
 * when the activity is in the background. The finished file needs no storage
 * permission: it lives under the app's own external files directory and is
 * shared with the package installer through a content URI.
 */
public final class ApkFetcher {

    public interface Listener {
        /** @param apk the downloaded file, or null on failure. */
        void onFinished(File apk, String error);
    }

    private static final long POLL_INTERVAL_MS = 700;
    private static final long POLL_LIMIT_MS = 10 * 60_000L;

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private long downloadId = -1;
    private File destination;
    private volatile boolean cancelled;

    public ApkFetcher(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public void cancel() {
        cancelled = true;
    }

    public void enqueue(ReleaseInfo release) {
        if (!release.hasApk()) {
            deliver(null, "release has no APK asset");
            return;
        }
        File dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) dir = context.getFilesDir();
        String name = release.apkName.isEmpty() ? "DroidDisasm.apk" : release.apkName;
        destination = new File(dir, name);
        if (destination.exists() && !destination.delete()) {
            // A stale file is harmless; the download manager overwrites it.
        }

        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(release.apkUrl))
                .setTitle(release.title)
                .setDescription(name)
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, name)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false);

        DownloadManager manager =
                (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) {
            deliver(null, "download manager unavailable");
            return;
        }
        try {
            downloadId = manager.enqueue(request);
        } catch (RuntimeException error) {
            deliver(null, error.getMessage());
            return;
        }
        watch(manager);
    }

    private void watch(DownloadManager manager) {
        Thread worker = new Thread(() -> poll(manager), "apk-download");
        worker.setDaemon(true);
        worker.start();
    }

    private void poll(DownloadManager manager) {
        DownloadManager.Query query = new DownloadManager.Query().setFilterById(downloadId);
        long deadline = System.currentTimeMillis() + POLL_LIMIT_MS;
        while (!cancelled && System.currentTimeMillis() < deadline) {
            try (Cursor cursor = manager.query(query)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int status = cursor.getInt(
                            cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                    if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        finish();
                        return;
                    }
                    if (status == DownloadManager.STATUS_FAILED) {
                        int reason = cursor.getInt(
                                cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
                        deliver(null, "download failed (" + reason + ")");
                        return;
                    }
                }
            } catch (RuntimeException error) {
                deliver(null, error.getMessage());
                return;
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        if (!cancelled) deliver(null, "download timed out");
    }

    private void finish() {
        File apk = destination;
        if (apk == null || !apk.isFile() || apk.length() == 0) {
            deliver(null, "downloaded file is missing");
            return;
        }
        deliver(apk, null);
    }

    private void deliver(File apk, String error) {
        main.post(() -> {
            if (!cancelled) listener.onFinished(apk, error);
        });
    }
}
