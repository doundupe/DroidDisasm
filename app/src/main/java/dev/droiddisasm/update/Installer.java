package dev.droiddisasm.update;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;

/** Hands a downloaded APK to the system package installer. */
public final class Installer {

    private Installer() {
    }

    public static Uri uriFor(Activity activity, File apk) {
        return FileProvider.getUriForFile(activity,
                activity.getPackageName() + ".updates", apk);
    }

    /** True when the app is already allowed to launch a package install. */
    public static boolean canInstall(Activity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true;
        return activity.getPackageManager().canRequestPackageInstalls();
    }

    /** Opens the per-app "install unknown apps" switch. */
    public static void requestPermission(Activity activity) {
        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + activity.getPackageName()));
        try {
            activity.startActivity(intent);
        } catch (RuntimeException ignored) {
            // Device without the settings screen; open() will report the failure.
        }
    }

    /** Launches the installer. Returns false when no installer accepted the APK. */
    public static boolean open(Activity activity, Uri apkUri) {
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(apkUri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // Prefer the platform installer so the user does not have to pick a
        // handler every time; fall back to the normal chooser.
        String[] installers = {
                "com.google.android.packageinstaller",
                "com.android.packageinstaller",
                "com.google.android.permissioncontroller",
                "com.android.permissioncontroller"
        };
        for (String name : installers) {
            Intent direct = new Intent(intent).setPackage(name);
            if (direct.resolveActivity(activity.getPackageManager()) != null) {
                try {
                    activity.startActivity(direct);
                    return true;
                } catch (RuntimeException ignored) {
                    // Locked-down build; try the next one.
                }
            }
        }
        try {
            activity.startActivity(intent);
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }
}
