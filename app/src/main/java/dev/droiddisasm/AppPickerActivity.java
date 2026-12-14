package dev.droiddisasm;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Lists installed launchable applications and the native libraries inside
 * their APK/split APKs. Returns the selected APK path plus entry name so the
 * browser can pull the library straight out of the archive.
 */
public final class AppPickerActivity extends AppCompatActivity {

    public static final String EXTRA_APK = "apk";
    public static final String EXTRA_APKS = "apks";
    public static final String EXTRA_ENTRY = "entry";
    public static final String EXTRA_PACKAGE = "package";
    public static final String EXTRA_TITLE = "title";

    private static final Pattern LIB_PATTERN =
            Pattern.compile("lib/([^/]+)/([^/]+\\.so)");

    private static final class LibEntry {
        final String apk;
        final String entry;
        final String abi;
        final String name;
        final long size;

        LibEntry(String apk, String entry, String abi, String name, long size) {
            this.apk = apk;
            this.entry = entry;
            this.abi = abi;
            this.name = name;
            this.size = size;
        }
    }

    private static final class AppEntry {
        String label;
        String packageName;
        boolean system;
        Drawable icon;
        ArrayList<String> apks = new ArrayList<>();
        ArrayList<LibEntry> libs = new ArrayList<>();
    }

    private static final Comparator<LibEntry> LIB_ORDER = (a, b) -> {
        boolean first = a.abi.equals("arm64-v8a");
        boolean other = b.abi.equals("arm64-v8a");
        if (first != other) return first ? -1 : 1;
        int abi = a.abi.compareTo(b.abi);
        return abi != 0 ? abi : a.name.compareToIgnoreCase(b.name);
    };

    private static final Comparator<AppEntry> APP_ORDER = (a, b) -> {
        if (a.system != b.system) return a.system ? 1 : -1;
        return a.label.compareToIgnoreCase(b.label);
    };

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ArrayList<AppEntry> apps = new ArrayList<>();
    private final ArrayList<LibEntry> libs = new ArrayList<>();
    private final ArrayList<Object> visible = new ArrayList<>();

    private boolean apkOnly;
    private AppEntry selected;
    private AppEntry openedPackage;
    private int lastFirstVisible;
    private String savedQuery = "";

    private TextView title;
    private TextView section;
    private EditText search;
    private ListView list;
    private TextView empty;
    private View progress;
    private PickerAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_app_picker);

        View root = findViewById(R.id.picker_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars());
            view.setPadding(0, bars.top, 0, bars.bottom);
            return insets;
        });

        title = findViewById(R.id.picker_title);
        section = findViewById(R.id.picker_section);
        search = findViewById(R.id.picker_search);
        list = findViewById(R.id.picker_list);
        empty = findViewById(R.id.picker_empty);
        progress = findViewById(R.id.picker_progress);
        adapter = new PickerAdapter();
        list.setAdapter(adapter);

        findViewById(R.id.picker_back).setOnClickListener(view -> onPickerBack());
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refresh();
            }
        });

        list.setOnItemClickListener((parent, view, position, id) -> {
            Object item = visible.get(position);
            if (item instanceof AppEntry) {
                openApplication((AppEntry) item);
            } else {
                deliver((LibEntry) item);
            }
        });

        String apk = getIntent().getStringExtra(EXTRA_APK);
        apkOnly = apk != null && !apk.isEmpty();
        if (apkOnly) {
            title.setText(getIntent().getStringExtra(EXTRA_TITLE) != null
                    ? getIntent().getStringExtra(EXTRA_TITLE) : "");
            search.setHint(R.string.search_libs);
        }
        selected = null;
        openedPackage = null;

        final String onlyApk = apk;
        executor.execute(() -> {
            ArrayList<AppEntry> loaded = new ArrayList<>();
            AppEntry single = null;
            try {
                if (apkOnly) {
                    single = buildSingleApk(onlyApk);
                    if (single != null) loaded.add(single);
                } else {
                    loaded.addAll(scanInstalled());
                    Collections.sort(loaded, APP_ORDER);
                }
            } catch (Throwable ignored) {
            }
            final ArrayList<AppEntry> result = loaded;
            final AppEntry only = single;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                apps.clear();
                apps.addAll(result);
                progress.setVisibility(View.GONE);
                if (apkOnly && only != null) {
                    openApplication(only);
                } else if (apps.isEmpty()) {
                    empty.setVisibility(View.VISIBLE);
                    adapter.notifyDataSetChanged();
                } else {
                    empty.setVisibility(View.GONE);
                    showApplications();
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        onPickerBack();
    }

    private void onPickerBack() {
        if (selected != null && !apkOnly) {
            selected = null;
            restoreSearch();
            showApplications();
            return;
        }
        setResult(RESULT_CANCELED);
        finish();
    }

    private AppEntry buildSingleApk(String apk) {
        AppEntry entry = new AppEntry();
        entry.packageName = getIntent().getStringExtra(EXTRA_PACKAGE);
        entry.label = getIntent().getStringExtra(EXTRA_TITLE);
        if (entry.label == null || entry.label.isEmpty()) {
            entry.label = new File(apk).getName();
        }
        entry.apks.add(apk);
        try {
            entry.libs.addAll(scanApks(Collections.singletonList(apk)));
        } catch (IOException ignored) {
        }
        Collections.sort(entry.libs, LIB_ORDER);
        return entry;
    }

    private ArrayList<AppEntry> scanInstalled() {
        ArrayList<AppEntry> found = new ArrayList<>();
        PackageManager manager = getPackageManager();
        Intent launchable = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> activities;
        try {
            activities = manager.queryIntentActivities(launchable, 0);
        } catch (Throwable error) {
            return found;
        }
        HashSet<String> seen = new HashSet<>();
        for (ResolveInfo info : activities) {
            ApplicationInfo application = info.activityInfo.applicationInfo;
            if (application == null || !seen.add(application.packageName)) continue;
            ArrayList<String> archives = new ArrayList<>();
            archives.add(application.sourceDir);
            if (application.splitSourceDirs != null) {
                archives.addAll(Arrays.asList(application.splitSourceDirs));
            }
            ArrayList<LibEntry> libs;
            try {
                libs = scanApks(archives);
            } catch (Throwable error) {
                continue;
            }
            if (libs.isEmpty()) continue;
            AppEntry entry = new AppEntry();
            entry.label = manager.getApplicationLabel(application).toString();
            entry.packageName = application.packageName;
            entry.system = (application.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            try {
                entry.icon = manager.getApplicationIcon(application);
            } catch (Throwable ignored) {
            }
            entry.apks.addAll(archives);
            entry.libs.addAll(libs);
            Collections.sort(entry.libs, LIB_ORDER);
            found.add(entry);
        }
        return found;
    }

    private ArrayList<LibEntry> scanApks(List<String> archives) throws IOException {
        ArrayList<LibEntry> result = new ArrayList<>();
        for (String archive : archives) {
            if (archive == null) continue;
            ZipFile zip = null;
            try {
                zip = new ZipFile(new File(archive));
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    Matcher matcher = LIB_PATTERN.matcher(entry.getName());
                    if (!matcher.matches()) continue;
                    result.add(new LibEntry(archive, entry.getName(),
                            matcher.group(1), matcher.group(2), entry.getSize()));
                }
            } finally {
                if (zip != null) {
                    try {
                        zip.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }
        return result;
    }

    private void openApplication(AppEntry entry) {
        savedQuery = search.getText().toString();
        lastFirstVisible = list.getFirstVisiblePosition();
        selected = entry;
        title.setText(entry.label);
        search.setText("");
        search.setHint(R.string.search_libs);
        section.setText(R.string.section_libraries);
        refresh();
        list.setSelection(0);
    }

    private void showApplications() {
        selected = null;
        title.setText(R.string.pick_app_title);
        search.setHint(R.string.search_apps);
        section.setText(R.string.section_packages);
        search.setText(savedQuery);
        search.setSelection(search.getText().length());
        refresh();
        list.setSelection(lastFirstVisible);
    }

    private void restoreSearch() {
        if (!savedQuery.isEmpty()) {
            search.setText(savedQuery);
            search.setSelection(search.getText().length());
        }
    }

    private void refresh() {
        String query = search.getText().toString().toLowerCase(Locale.ROOT);
        visible.clear();
        if (selected == null) {
            for (AppEntry entry : apps) {
                if (entry.label.toLowerCase(Locale.ROOT).contains(query)
                        || (entry.packageName != null
                        && entry.packageName.contains(query))) {
                    visible.add(entry);
                }
            }
            empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        } else {
            for (LibEntry entry : selected.libs) {
                String haystack = (entry.name + " " + entry.abi).toLowerCase(Locale.ROOT);
                if (haystack.contains(query)) visible.add(entry);
            }
            empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        }
        adapter.notifyDataSetChanged();
    }

    private void deliver(LibEntry entry) {
        Intent result = new Intent();
        result.putExtra(EXTRA_APK, entry.apk);
        result.putStringArrayListExtra(EXTRA_APKS,
                new ArrayList<>(selected != null ? selected.apks
                        : Collections.singletonList(entry.apk)));
        result.putExtra(EXTRA_ENTRY, entry.entry);
        result.putExtra(EXTRA_PACKAGE,
                selected != null ? selected.packageName : null);
        result.putExtra(EXTRA_TITLE,
                (selected != null ? selected.label : entry.name) + " · " + entry.name);
        setResult(RESULT_OK, result);
        finish();
    }

    private static String sizeText(long bytes) {
        if (bytes >= 1_048_576L) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / 1_048_576.0d);
        }
        return Math.max(1L, bytes / 1024L) + " KB";
    }

    private final class PickerAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return visible.size();
        }

        @Override
        public Object getItem(int position) {
            return visible.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            if (row == null) {
                row = LayoutInflater.from(AppPickerActivity.this)
                        .inflate(R.layout.row_app, parent, false);
            }
            ImageView icon = row.findViewById(R.id.app_icon);
            TextView name = row.findViewById(R.id.app_name);
            TextView detail = row.findViewById(R.id.app_detail);
            Object item = visible.get(position);
            if (item instanceof AppEntry) {
                AppEntry entry = (AppEntry) item;
                icon.setVisibility(View.VISIBLE);
                icon.setImageDrawable(entry.icon);
                name.setText(entry.label);
                name.setTypeface(Typeface.MONOSPACE);
                detail.setText(getString(entry.system
                                ? R.string.app_detail_system : R.string.app_detail,
                        entry.packageName != null ? entry.packageName : "",
                        entry.libs.size()));
            } else {
                LibEntry entry = (LibEntry) item;
                icon.setVisibility(View.INVISIBLE);
                name.setText(entry.name);
                name.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                String text = entry.abi + " · " + sizeText(entry.size);
                if (entry.name.equals("libil2cpp.so")) text += " · IL2CPP";
                detail.setText(text);
            }
            return row;
        }
    }
}
