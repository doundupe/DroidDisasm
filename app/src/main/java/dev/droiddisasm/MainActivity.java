package dev.droiddisasm;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ArrayAdapter;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.tabs.TabLayout;

import dev.droiddisasm.analysis.Demangler;
import dev.droiddisasm.analysis.Function;
import dev.droiddisasm.analysis.Instruction;
import dev.droiddisasm.analysis.Library;
import dev.droiddisasm.analysis.Pseudocode;
import dev.droiddisasm.analysis.Signature;
import dev.droiddisasm.analysis.StringItem;
import dev.droiddisasm.elf.ElfRelocation;
import dev.droiddisasm.elf.ElfSection;
import dev.droiddisasm.elf.ElfSegment;
import dev.droiddisasm.elf.ElfSymbol;
import dev.droiddisasm.export.ApiDump;
import dev.droiddisasm.export.GgScript;
import dev.droiddisasm.export.HookSource;
import dev.droiddisasm.il2cpp.Metadata;
import dev.droiddisasm.il2cpp.Il2CppResolver;
import dev.droiddisasm.ui.GraphView;
import dev.droiddisasm.ui.LineAdapter;
import dev.droiddisasm.ui.NavBandView;
import dev.droiddisasm.ui.Ui;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** The single browser window: tabs, listing, filters, menu and home page. */
public final class MainActivity extends AppCompatActivity {

    private static final int TAB_VIEW = 0;
    private static final int TAB_PSEUDO = 1;
    private static final int TAB_GRAPH = 2;
    private static final int TAB_HEX = 3;
    private static final int TAB_FUNCTIONS = 4;
    private static final int TAB_STRINGS = 5;
    private static final int TAB_NAMES = 6;
    private static final int TAB_IMPORTS = 7;
    private static final int TAB_IL2CPP = 8;
    private static final int TAB_XREFS = 9;
    private static final int TAB_SEARCH = 10;
    private static final int TAB_SEGMENTS = 11;
    private static final int TAB_INFO = 12;
    private static final int TAB_NOTES = 13;
    private static final int TAB_DIFF = 14;
    private static final int TAB_RELOCS = 15;

    private static final int MAX_LIST_ROWS = 20_000;
    private static final int MAX_SEARCH_ROWS = 2_000;
    private static final int MAX_FILE_BYTES = 256 * 1024 * 1024;

    private static final String PREFS = "droiddisasm";
    private static final String KEY_HISTORY = "history";
    private static final String KEY_NOTES = "notes:";
    private static final String KEY_UPDATE_CHECK = "update_check";
    private static final String KEY_UPDATE_STAMP = "update_stamp";
    private static final long UPDATE_INTERVAL_MS = 6 * 60 * 60 * 1000L;

    private static final int[] TAB_TITLES = {
            R.string.tab_view, R.string.tab_pseudo, R.string.tab_graph,
            R.string.tab_hex, R.string.tab_functions, R.string.tab_strings,
            R.string.tab_names, R.string.tab_imports, R.string.tab_il2cpp,
            R.string.tab_xrefs, R.string.tab_search, R.string.tab_segments,
            R.string.tab_info, R.string.tab_notes, R.string.tab_diff,
            R.string.tab_relocs
    };

    private static final String[] LANGUAGES = {"en"};
    private static final String[] LANGUAGE_NAMES = {"English"};

    // ------------------------------------------------------------------ state

    private Library library;
    private dev.droiddisasm.script.ScriptPanel scriptPanel;
    private int tab = TAB_VIEW;
    private long cursorAddress = -1;
    private long anchor = -1;
    private int selectedRow = -1;
    private int generation;
    private int searchMode;
    private int graphMode;
    private String filterText = "";
    private final Deque<Long> backStack = new ArrayDeque<>();
    private final List<Row> rows = new ArrayList<>();
    private final Set<Long> bookmarks = new TreeSet<>();
    private List<Long> xrefs = new ArrayList<>();
    private long xrefTarget = -1;
    private String exportKind;
    private byte[] archiveSource;
    private String archiveSourcePath;
    private String archiveEntry;
    private String archiveName;
    private String exportImage;
    private int exportMax;
    private int il2cppClass = -1;
    private int il2cppImage = -1;
    private int dumpMax = 5000;
    private int diffMode;
    private Library diffOld;
    private String diffOldName = "";
    private final List<DiffItem> diffItems = new ArrayList<>();
    private int diffChanged;
    private int diffAdded;
    private int diffRemoved;
    private int diffMoved;
    private int diffSame;

    private dev.droiddisasm.update.UpdateChecker updateChecker;
    private dev.droiddisasm.update.ApkFetcher apkFetcher;
    private android.net.Uri pendingApkUri;
    private android.net.Uri pendingExportApk;
    private String pendingApkVersion = "";

    private static final class DiffItem {
        final int kind;
        final long newAddress;
        final long oldAddress;
        final String name;

        DiffItem(int kind, long newAddress, long oldAddress, String name) {
            this.kind = kind;
            this.newAddress = newAddress;
            this.oldAddress = oldAddress;
            this.name = name;
        }
    }

    private static final String[] METADATA_ENTRIES = {
            "assets/bin/Data/Managed/Metadata/global-metadata.dat",
            "assets/bin/Data/Metadata/global-metadata.dat"
    };

    // ------------------------------------------------------------------- views

    private View workspace;
    private View home;
    private TabLayout tabs;
    private EditText filter;
    private LinearLayout filterButtons;
    private LinearLayout chips;
    private View filterRow;
    private View chipScroll;
    private ListView list;
    private GraphView graph;
    private NavBandView band;
    private TextView status;
    private TextView fileTitle;
    private TextView output;
    private TextView outputTitle;
    private ScrollView outputScroll;
    private View progressOverlay;
    private TextView homeEmpty;
    private TextView homeReturn;
    private LinearLayout history;
    private LinearLayout languages;
    private TextView homeLanguage;

    private LineAdapter adapter;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private ActivityResultLauncher<String[]> openDocument;
    private ActivityResultLauncher<String> createDocument;
    private ActivityResultLauncher<Intent> pickApps;
    private ActivityResultLauncher<String[]> openMetadata;
    private ActivityResultLauncher<String[]> openOldDocument;
    private boolean pickingOldApp;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars());
            view.setPadding(0, bars.top, 0, bars.bottom);
            return insets;
        });

        workspace = findViewById(R.id.workspace);
        home = findViewById(R.id.home);
        tabs = findViewById(R.id.tabs);
        filter = findViewById(R.id.filter);
        filterButtons = findViewById(R.id.filter_buttons);
        chips = findViewById(R.id.chips);
        filterRow = findViewById(R.id.filter_row);
        chipScroll = findViewById(R.id.chip_scroll);
        list = findViewById(R.id.list);
        graph = findViewById(R.id.graph);
        band = findViewById(R.id.band);
        status = findViewById(R.id.status);
        fileTitle = findViewById(R.id.file_title);
        output = findViewById(R.id.output);
        outputTitle = findViewById(R.id.output_title);
        outputScroll = findViewById(R.id.output_scroll);
        progressOverlay = findViewById(R.id.progress_overlay);
        homeEmpty = findViewById(R.id.home_empty);
        homeReturn = findViewById(R.id.home_return);
        history = findViewById(R.id.history);
        languages = findViewById(R.id.languages);
        homeLanguage = findViewById(R.id.home_language);

        adapter = new LineAdapter(this);
        adapter.setTextSizeSp(11f);
        list.setAdapter(adapter);
        scriptPanel = new dev.droiddisasm.script.ScriptPanel(this);

        openDocument = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::onDocumentPicked);
        createDocument = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/octet-stream"),
                this::onExportTarget);
        pickApps = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                this::onAppPicked);
        openMetadata = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::onMetadataPicked);
        openOldDocument = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::onOldDocumentPicked);

        buildTabs();
        wireMenu();
        wireHome();
        wireList();

        band.setOnAddressClickListener(address -> navigateTo(address, true));
        graph.setOnBlockClickListener(address -> {
            cursorAddress = address;
            band.setCursor(address);
            updateStatus();
        });
        outputTitle.setOnClickListener(view -> toggleOutput());

        appendOutput("DroidDisasm ready.");
        showHome(true);
        handleIntent(getIntent());
        autoCheckForUpdates();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingApkUri != null
                && dev.droiddisasm.update.Installer.canInstall(this)) {
            android.net.Uri apk = pendingApkUri;
            pendingApkUri = null;
            if (!dev.droiddisasm.update.Installer.open(this, apk)) {
                toast(getString(R.string.update_no_installer));
            }
        }
        if (pendingExportApk != null
                && dev.droiddisasm.update.Installer.canInstall(this)) {
            android.net.Uri apk = pendingExportApk;
            pendingExportApk = null;
            promptInstallApk(apk);
        }
    }

    @Override
    protected void onDestroy() {
        if (updateChecker != null) {
            updateChecker.cancel();
            updateChecker = null;
        }
        if (apkFetcher != null) {
            apkFetcher.cancel();
            apkFetcher = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri data = intent.getData();
        String scheme = data.getScheme();
        if (scheme == null) return;
        loadUri(data);
    }

    @Override
    public void onBackPressed() {
        if (scriptPanel != null && scriptPanel.isVisible()) {
            scriptPanel.close();
            return;
        }
        if (home.getVisibility() == View.VISIBLE) {
            if (library != null) {
                showHome(false);
            } else {
                super.onBackPressed();
            }
            return;
        }
        if (!backStack.isEmpty()) {
            long address = backStack.pop();
            navigateTo(address, false);
            return;
        }
        if (library != null && tab == TAB_IL2CPP && il2cppClass >= 0) {
            il2cppClass = -1;
            rebuild();
            return;
        }
        showHome(true);
    }

    // --------------------------------------------------------------------- tabs

    private void buildTabs() {
        for (int title : TAB_TITLES) tabs.addTab(tabs.newTab().setText(title));
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab selected) {
                tab = selected.getPosition();
                onTabChanged();
            }

            @Override
            public void onTabUnselected(TabLayout.Tab unselected) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab reselected) {
                rebuild();
            }
        });
    }

    private void onTabChanged() {
        if (library == null) return;
        graph.setVisibility(tab == TAB_GRAPH ? View.VISIBLE : View.GONE);
        list.setVisibility(tab == TAB_GRAPH ? View.GONE : View.VISIBLE);
        filterRow.setVisibility(showsFilter() ? View.VISIBLE : View.GONE);
        buildFilterButtons();
        buildChips();
        updateFilterHint();
        rebuild();
    }

    private boolean showsFilter() {
        return tab == TAB_VIEW || tab == TAB_SEARCH || tab == TAB_FUNCTIONS
                || tab == TAB_STRINGS || tab == TAB_NAMES || tab == TAB_IMPORTS
                || tab == TAB_IL2CPP || tab == TAB_SEGMENTS || tab == TAB_NOTES
                || tab == TAB_DIFF || tab == TAB_RELOCS;
    }

    private void updateFilterHint() {
        if (tab == TAB_VIEW) {
            filter.setHint(R.string.hint_disasm);
        } else if (tab == TAB_SEARCH) {
            filter.setHint(searchMode == 2 ? R.string.hint_bytes : R.string.hint_search);
        } else {
            filter.setHint(R.string.filter_hint);
        }
    }

    private void buildFilterButtons() {
        filterButtons.removeAllViews();
        if (tab == TAB_VIEW) {
            filterButtons.addView(button("▲", () -> stepSelection(-1)));
            filterButtons.addView(button("▼", () -> stepSelection(1)));
            filterButtons.addView(button(getString(R.string.button_all), () -> {
                filter.setText("");
                rebuild();
            }));
        } else if (tab == TAB_SEARCH) {
            filterButtons.addView(button(getString(R.string.button_go), this::runSearch));
        }
    }

    private void buildChips() {
        chips.removeAllViews();
        String[] labels = null;
        int selected = 0;
        if (tab == TAB_GRAPH) {
            labels = new String[]{getString(R.string.chip_flow), getString(R.string.chip_calls)};
            selected = graphMode;
        } else if (tab == TAB_SEARCH) {
            labels = new String[]{getString(R.string.chip_names),
                    getString(R.string.chip_disasm), getString(R.string.chip_bytes)};
            selected = searchMode;
        } else if (tab == TAB_DIFF) {
            labels = new String[]{getString(R.string.diff_chip_diff),
                    getString(R.string.diff_chip_changed), getString(R.string.diff_chip_added),
                    getString(R.string.diff_chip_removed), getString(R.string.diff_chip_moved)};
        } else if (tab == TAB_IL2CPP && library != null && library.metadata() != null) {
            Metadata metadata = library.metadata();
            String image = il2cppImage < 0 ? getString(R.string.il2cpp_all)
                    : metadata.imageName(il2cppImage);
            labels = new String[]{getString(R.string.il2cpp_image, image),
                    getString(R.string.il2cpp_dump)};
        }
        if (labels == null) {
            chipScroll.setVisibility(View.GONE);
            return;
        }
        chipScroll.setVisibility(View.VISIBLE);
        final String[] finalLabels = labels;
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView chip = chip(labels[i], () -> {
                if (tab == TAB_GRAPH) {
                    graphMode = index;
                    rebuild();
                } else if (tab == TAB_SEARCH) {
                    searchMode = index;
                    graphMode = index;
                    updateFilterHint();
                    rebuild();
                } else if (tab == TAB_DIFF) {
                    diffMode = index;
                    rebuild();
                } else if (tab == TAB_IL2CPP) {
                    if (index == 0 && library != null && library.metadata() != null) {
                        int count = library.metadata().imageCount();
                        il2cppImage++;
                        if (il2cppImage >= count) il2cppImage = -1;
                        il2cppClass = -1;
                        rebuild();
                    } else if (index == 1) {
                        showDumpDialog();
                    }
                }
                buildChips();
            });
            if (i == selected) {
                chip.setTextColor(Ui.color(this, R.color.ab_accent));
                chip.setBackgroundResource(R.drawable.bg_chip_selected);
            }
            chips.addView(chip);
        }
    }

    private TextView button(String label, Runnable action) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(12f);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextColor(Ui.color(this, R.color.ab_accent));
        view.setGravity(Gravity.CENTER);
        view.setMinWidth(dp(44));
        view.setMinHeight(dp(40));
        view.setPadding(dp(10), 0, dp(10), 0);
        view.setBackgroundResource(R.drawable.bg_chip);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        params.setMarginStart(dp(6));
        view.setLayoutParams(params);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private TextView chip(String label, Runnable action) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(12f);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextColor(Ui.color(this, R.color.ab_text_muted));
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(12), 0, dp(12), 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        params.setMarginEnd(dp(6));
        view.setLayoutParams(params);
        view.setBackgroundResource(R.drawable.bg_chip);
        view.setFocusable(true);
        view.setClickable(true);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // -------------------------------------------------------------------- menu

    private void wireMenu() {
        findViewById(R.id.menu_back).setOnClickListener(v -> onBackPressed());
        findViewById(R.id.menu_open).setOnClickListener(v -> pickFile());
        findViewById(R.id.menu_apps).setOnClickListener(v -> openAppPicker());
        findViewById(R.id.menu_jump).setOnClickListener(v -> showJumpDialog());
        findViewById(R.id.menu_edit).setOnClickListener(v -> showEditDialog());
        findViewById(R.id.menu_xrefs).setOnClickListener(v -> findXrefs());
        findViewById(R.id.menu_graph).setOnClickListener(v -> selectTab(TAB_GRAPH));
        findViewById(R.id.menu_pseudo).setOnClickListener(v -> selectTab(TAB_PSEUDO));
        findViewById(R.id.menu_python).setOnClickListener(v -> scriptPanel.open());
        findViewById(R.id.menu_search).setOnClickListener(v -> selectTab(TAB_SEARCH));
        findViewById(R.id.menu_export).setOnClickListener(v -> showExportDialog());
        findViewById(R.id.menu_help).setOnClickListener(v -> showHelp());
        findViewById(R.id.menu_overflow).setOnClickListener(v -> showActions());
    }

    /** One sheet for every library action, so nothing hides behind a swipe. */
    private void showActions() {
        String[] labels = {
                getString(R.string.menu_open),
                getString(R.string.menu_apps),
                getString(R.string.menu_jump),
                getString(R.string.menu_edit),
                getString(R.string.menu_xrefs),
                getString(R.string.menu_graph),
                getString(R.string.menu_pseudo),
                getString(R.string.menu_python),
                getString(R.string.menu_search),
                getString(R.string.menu_export),
                getString(R.string.menu_help)
        };
        final int[] targets = {
                R.id.menu_open, R.id.menu_apps, R.id.menu_jump,
                R.id.menu_edit, R.id.menu_xrefs, R.id.menu_graph,
                R.id.menu_pseudo, R.id.menu_python, R.id.menu_search,
                R.id.menu_export, R.id.menu_help
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.actions)
                .setItems(labels, (dialog, which) ->
                        findViewById(targets[which]).performClick())
                .setNegativeButton(R.string.dlg_close, null)
                .show();
    }

    private void selectTab(int index) {
        TabLayout.Tab target = tabs.getTabAt(index);
        if (target == null) return;
        if (tab == index) {
            rebuild();
        } else {
            target.select();
        }
    }

    private void showJumpDialog() {
        if (library == null) {
            appendOutput(getString(R.string.cannot_open));
            return;
        }
        EditText input = dialogInput(getString(R.string.goto_title), "");
        new AlertDialog.Builder(this)
                .setTitle(R.string.goto_title)
                .setView(input)
                .setPositiveButton(R.string.button_go, (dialog, which) ->
                        jumpTo(input.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void jumpTo(String value) {
        if (library == null || value.isEmpty()) {
            appendOutput(getString(R.string.bad_address));
            return;
        }
        long address = -1;
        try {
            String text = value.toLowerCase(Locale.US);
            if (text.startsWith("0x")) text = text.substring(2);
            address = Long.parseUnsignedLong(text, 16);
        } catch (NumberFormatException ignored) {
            Function named = findFunctionByName(value);
            if (named != null) address = named.start;
        }
        if (address < 0) {
            appendOutput(getString(R.string.bad_address));
            return;
        }
        navigateTo(address, true);
    }

    private Function findFunctionByName(String name) {
        for (Function function : library.functions()) {
            if (library.nameOf(function).equalsIgnoreCase(name)) return function;
        }
        for (Function function : library.functions()) {
            if (library.nameOf(function).toLowerCase(Locale.US)
                    .contains(name.toLowerCase(Locale.US))) return function;
        }
        return null;
    }

    // ------------------------------------------------------------------- home

    private void wireHome() {
        homeLanguage.setText(getString(R.string.home_language, currentLanguageName()));
        homeReturn.setOnClickListener(v -> showHome(false));
        findViewById(R.id.home_apps).setOnClickListener(v -> openAppPicker());
        findViewById(R.id.home_file).setOnClickListener(v -> pickFile());
        findViewById(R.id.home_metadata).setOnClickListener(v -> pickMetadata());
        findViewById(R.id.home_python).setOnClickListener(v -> scriptPanel.open());
        homeLanguage.setOnClickListener(v -> toggleLanguages());
        findViewById(R.id.home_updates).setOnClickListener(v -> toggleUpdateCheck());
        findViewById(R.id.home_check).setOnClickListener(v -> checkForUpdates(true));
        findViewById(R.id.home_clear).setOnClickListener(v -> clearHistory());
        homeEmpty.setOnClickListener(null);
        buildLanguages();
        buildHistory();
        refreshUpdateRow();
    }

    private void refreshUpdateRow() {
        TextView row = findViewById(R.id.home_updates);
        row.setText(getString(R.string.home_updates,
                getString(updateCheckEnabled() ? R.string.update_on : R.string.update_off)));
    }

    private boolean updateCheckEnabled() {
        return getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(KEY_UPDATE_CHECK, true);
    }

    private void toggleUpdateCheck() {
        boolean next = !updateCheckEnabled();
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_UPDATE_CHECK, next).apply();
        refreshUpdateRow();
        if (next) checkForUpdates(false);
    }

    // -------------------------------------------------------------- updates

    private void checkForUpdates(boolean manual) {
        if (updateChecker != null) {
            if (manual) toast(getString(R.string.update_checking));
            return;
        }
        if (manual) toast(getString(R.string.update_checking));
        updateChecker = new dev.droiddisasm.update.UpdateChecker(BuildConfig.VERSION_NAME,
                (release, error) -> {
                    updateChecker = null;
                    if (isFinishing() || isDestroyed()) return;
                    if (release == null) {
                        if (manual) toast(getString(R.string.update_failed,
                                error == null ? "" : error));
                        return;
                    }
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putLong(KEY_UPDATE_STAMP, System.currentTimeMillis()).apply();
                    if (!release.isNewerThan(BuildConfig.VERSION_NAME)) {
                        if (manual) toast(getString(R.string.update_latest,
                                BuildConfig.VERSION_NAME));
                        return;
                    }
                    showUpdateDialog(release);
                });
        updateChecker.start();
    }

    private void autoCheckForUpdates() {
        if (!updateCheckEnabled()) return;
        long last = getSharedPreferences(PREFS, MODE_PRIVATE).getLong(KEY_UPDATE_STAMP, 0);
        if (System.currentTimeMillis() - last < UPDATE_INTERVAL_MS) return;
        checkForUpdates(false);
    }

    private void showUpdateDialog(dev.droiddisasm.update.ReleaseInfo release) {
        String notes = dev.droiddisasm.update.ReleaseNotes.plain(release.notes);
        if (notes.length() > 4000) notes = notes.substring(0, 4000) + "…";
        if (notes.isEmpty()) notes = getString(R.string.update_no_notes);

        TextView body = new TextView(this);
        body.setText(notes);
        body.setTextSize(13f);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setTextColor(getColor(R.color.ab_text));
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad / 2, pad, pad / 2);
        ScrollView scroller = new ScrollView(this);
        scroller.addView(body);
        int maxHeight = Math.round(200 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(scroller, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxHeight));

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.update_title, release.version()))
                .setView(frame)
                .setNegativeButton(R.string.update_later, null);
        if (release.hasApk()) {
            builder.setPositiveButton(R.string.update_install,
                    (dialog, which) -> downloadRelease(release));
            builder.setNeutralButton(R.string.update_page,
                    (dialog, which) -> openReleasePage(release));
        } else {
            builder.setPositiveButton(R.string.update_page,
                    (dialog, which) -> openReleasePage(release));
        }
        builder.show();
    }

    private void openReleasePage(dev.droiddisasm.update.ReleaseInfo release) {
        if (release.pageUrl.isEmpty()) {
            toast(getString(R.string.update_no_page));
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(release.pageUrl)));
        } catch (RuntimeException error) {
            toast(getString(R.string.update_no_page));
        }
    }

    private void downloadRelease(dev.droiddisasm.update.ReleaseInfo release) {
        toast(getString(R.string.update_downloading, release.version()));
        final String version = release.version();
        apkFetcher = new dev.droiddisasm.update.ApkFetcher(this, (apk, error) -> {
            apkFetcher = null;
            if (isFinishing() || isDestroyed()) return;
            if (apk == null) {
                toast(getString(R.string.update_download_failed,
                        error == null ? "" : error));
                return;
            }
            offerInstall(apk, version);
        });
        apkFetcher.enqueue(release);
    }

    private void offerInstall(java.io.File apk, String version) {
        try {
            pendingApkUri = dev.droiddisasm.update.Installer.uriFor(this, apk);
            pendingApkVersion = version;
        } catch (RuntimeException error) {
            toast(getString(R.string.update_no_installer));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.update_title, version))
                .setMessage(getString(R.string.update_ready, version))
                .setPositiveButton(R.string.update_install_now, (dialog, which) -> installPending())
                .setNegativeButton(R.string.update_later, null)
                .show();
    }

    private void installPending() {
        if (pendingApkUri == null) return;
        if (!dev.droiddisasm.update.Installer.canInstall(this)) {
            toast(getString(R.string.update_permission));
            dev.droiddisasm.update.Installer.requestPermission(this);
            return;
        }
        if (!dev.droiddisasm.update.Installer.open(this, pendingApkUri)) {
            toast(getString(R.string.update_no_installer));
        }
    }

    private void showHome(boolean visible) {
        home.setVisibility(visible ? View.VISIBLE : View.GONE);
        workspace.setVisibility(visible ? View.GONE : View.VISIBLE);
        homeReturn.setVisibility(library == null ? View.GONE : View.VISIBLE);
        findViewById(R.id.home_metadata).setVisibility(
                library == null ? View.GONE : View.VISIBLE);
        findViewById(R.id.home_python).setVisibility(
                library == null ? View.GONE : View.VISIBLE);
        if (visible) buildHistory();
    }

    private String currentLanguageName() {
        LocaleListCompat locales = AppCompatDelegate.getApplicationLocales();
        String tag = locales.isEmpty() ? "en" : locales.toLanguageTags();
        for (int i = 0; i < LANGUAGES.length; i++) {
            if (tag.equalsIgnoreCase(LANGUAGES[i])
                    || tag.toLowerCase(Locale.US).startsWith(
                    LANGUAGES[i].toLowerCase(Locale.US) + "-")) {
                return locales.isEmpty()
                        ? LANGUAGE_NAMES[i] + " (Default)" : LANGUAGE_NAMES[i];
            }
        }
        return LANGUAGE_NAMES[0] + " (Default)";
    }

    private void toggleLanguages() {
        languages.setVisibility(languages.getVisibility() == View.VISIBLE
                ? View.GONE : View.VISIBLE);
    }

    private void buildLanguages() {
        languages.removeAllViews();
        for (int i = 0; i < LANGUAGES.length; i++) {
            final String tag = LANGUAGES[i];
            TextView item = new TextView(this);
            item.setText(LANGUAGE_NAMES[i]);
            item.setTextSize(14f);
            item.setTypeface(android.graphics.Typeface.MONOSPACE);
            item.setTextColor(Ui.color(this, R.color.ab_text));
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), 0, dp(16), 0);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
            params.topMargin = dp(8);
            item.setLayoutParams(params);
            item.setBackgroundResource(R.drawable.bg_card);
            item.setFocusable(true);
            item.setOnClickListener(v -> {
                AppCompatDelegate.setApplicationLocales(
                        LocaleListCompat.forLanguageTags(tag));
            });
            languages.addView(item);
        }
    }

    private void buildHistory() {
        history.removeAllViews();
        JSONArray entries = readHistory();
        homeEmpty.setVisibility(entries.length() == 0 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            String uri = entry.optString("uri");
            String title = entry.optString("title");
            if (uri.isEmpty()) continue;
            TextView item = new TextView(this);
            item.setText(title);
            item.setTextSize(14f);
            item.setTypeface(android.graphics.Typeface.MONOSPACE);
            item.setTextColor(Ui.color(this, R.color.ab_text));
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), 0, dp(16), 0);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
            params.topMargin = dp(8);
            item.setLayoutParams(params);
            item.setBackgroundResource(R.drawable.bg_card);
            item.setFocusable(true);
            item.setClickable(true);
            item.setOnClickListener(v -> loadUri(Uri.parse(uri)));
            history.addView(item);
        }
    }

    private void clearHistory() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .remove(KEY_HISTORY).apply();
        buildHistory();
    }

    private JSONArray readHistory() {
        SharedPreferences preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        try {
            return new JSONArray(preferences.getString(KEY_HISTORY, "[]"));
        } catch (Exception error) {
            return new JSONArray();
        }
    }

    private void remember(Uri uri, String title) {
        JSONArray old = readHistory();
        JSONArray fresh = new JSONArray();
        try {
            fresh.put(new JSONObject().put("uri", uri.toString()).put("title", title));
        } catch (Exception ignored) {
            return;
        }
        for (int i = 0; i < old.length(); i++) {
            JSONObject entry = old.optJSONObject(i);
            if (entry == null) continue;
            if (entry.optString("uri").equals(uri.toString())) continue;
            if (fresh.length() >= 12) break;
            fresh.put(entry);
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_HISTORY, fresh.toString()).apply();
        buildHistory();
    }

    // -------------------------------------------------------------- scripting

    public String scriptLibraryName() {
        return library == null ? "" : library.displayName();
    }

    public Library scriptLibrary() {
        return library;
    }

    public void hideHomeForScript() {
        home.setVisibility(View.GONE);
    }

    public boolean scriptBookmarked(long address) {
        return bookmarks.contains(address);
    }

    public void scriptSetBookmarked(long address, boolean on) {
        if (on) {
            bookmarks.add(address);
        } else {
            bookmarks.remove(address);
        }
    }

    public void onScriptChanged() {
        saveNotes();
        if (library != null) rebuild();
    }

    // ------------------------------------------------------- metadata storage

    private File metadataFile(String libraryPath) {
        String digest;
        try {
            java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = sha.digest(libraryPath.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder text = new StringBuilder(hash.length * 2);
            for (byte value : hash) text.append(String.format(Locale.US, "%02x", value & 0xff));
            digest = text.toString();
        } catch (Exception ignored) {
            digest = Integer.toHexString(libraryPath.hashCode());
        }
        File dir = new File(getFilesDir(), "metadata");
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        return new File(dir, digest + ".dat");
    }

    private void persistMetadata(String libraryPath, byte[] data) {
        if (libraryPath == null || data == null || data.length == 0) return;
        File file = metadataFile(libraryPath);
        if (file == null) return;
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
            out.write(data);
        } catch (Throwable ignored) {
            // A missing copy only means the metadata must be attached again.
        }
    }

    private byte[] readPersistedMetadata(String libraryPath) {
        if (libraryPath == null) return null;
        File file = metadataFile(libraryPath);
        if (file == null || !file.isFile()) return null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            return readStream(in);
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------- notes persistence

    private String notesKey(Library source) {
        return KEY_NOTES + source.path();
    }

    private void saveNotes() {
        if (library == null) return;
        try {
            JSONObject root = new JSONObject();
            JSONObject names = new JSONObject();
            for (Map.Entry<Long, String> entry : library.userNames().entrySet()) {
                names.put(Long.toHexString(entry.getKey()), entry.getValue());
            }
            root.put("names", names);
            JSONObject comments = new JSONObject();
            for (Map.Entry<Long, String> entry : library.comments().entrySet()) {
                comments.put(Long.toHexString(entry.getKey()), entry.getValue());
            }
            root.put("comments", comments);
            JSONArray marks = new JSONArray();
            for (long bookmark : bookmarks) marks.put(Long.toHexString(bookmark));
            root.put("bookmarks", marks);
            JSONArray patches = new JSONArray();
            for (Map.Entry<Long, Library.Patch> entry : library.patches().entrySet()) {
                Library.Patch patch = entry.getValue();
                patches.put(new JSONObject()
                        .put("a", Long.toHexString(patch.address))
                        .put("b", hex(patch.before))
                        .put("f", hex(patch.after))
                        .put("l", patch.label));
            }
            root.put("patches", patches);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(notesKey(library), root.toString()).apply();
        } catch (Throwable ignored) {
            // Persistence is best-effort; the session keeps working.
        }
    }

    private void restoreNotes(Library loaded) {
        String raw = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(notesKey(loaded), null);
        if (raw == null) return;
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject names = root.optJSONObject("names");
            if (names != null) {
                java.util.Iterator<String> keys = names.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    loaded.rename(parseAddress(key), names.optString(key, ""));
                }
            }
            JSONObject comments = root.optJSONObject("comments");
            if (comments != null) {
                java.util.Iterator<String> keys = comments.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    loaded.setComment(parseAddress(key), comments.optString(key, ""));
                }
            }
            JSONArray marks = root.optJSONArray("bookmarks");
            if (marks != null) {
                for (int i = 0; i < marks.length(); i++) {
                    bookmarks.add(parseAddress(marks.optString(i)));
                }
            }
            JSONArray patches = root.optJSONArray("patches");
            if (patches != null) {
                for (int i = 0; i < patches.length(); i++) {
                    JSONObject item = patches.optJSONObject(i);
                    if (item == null) continue;
                    byte[] before = unhex(item.optString("b"));
                    byte[] after = unhex(item.optString("f"));
                    if (after == null || after.length == 0) continue;
                    loaded.restorePatch(parseAddress(item.optString("a")),
                            before, after, item.optString("l"));
                }
            }
        } catch (Throwable ignored) {
            // A damaged record should not keep the library from opening.
        }
    }

    private static long parseAddress(String text) {
        try {
            return Long.parseUnsignedLong(text.trim(), 16);
        } catch (Throwable error) {
            return 0;
        }
    }

    private static String hex(byte[] bytes) {
        if (bytes == null) return "";
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            text.append(String.format(Locale.US, "%02x", value & 0xff));
        }
        return text.toString();
    }

    private static byte[] unhex(String text) {
        if (text == null || text.isEmpty() || text.length() % 2 != 0) return null;
        byte[] bytes = new byte[text.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            try {
                bytes[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
            } catch (NumberFormatException error) {
                return null;
            }
        }
        return bytes;
    }

    // ---------------------------------------------------------------- file open

    private void pickFile() {
        try {
            openDocument.launch(new String[]{"*/*"});
        } catch (Exception error) {
            appendOutput(getString(R.string.cannot_open));
        }
    }

    private void openAppPicker() {
        try {
            pickApps.launch(new Intent(this, AppPickerActivity.class));
        } catch (Exception error) {
            appendOutput(getString(R.string.cannot_open));
        }
    }

    private void pickMetadata() {
        if (library == null) {
            appendOutput(getString(R.string.no_il2cpp));
            return;
        }
        try {
            openMetadata.launch(new String[]{"*/*"});
        } catch (Exception error) {
            appendOutput(getString(R.string.cannot_open));
        }
    }

    private void onMetadataPicked(Uri uri) {
        if (uri == null || library == null) return;
        setBusy(true);
        new Thread(() -> {
            try {
                byte[] data = readUri(uri);
                Metadata metadata = new Metadata(data);
                runOnUiThread(() -> {
                    setBusy(false);
                    applyMetadata(metadata);
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false);
                    appendOutput("Metadata: " + error.getMessage());
                });
            }
        }).start();
    }

    private void applyMetadata(Metadata metadata) {
        if (library == null) return;
        library.setMetadata(metadata);
        Il2CppResolver.resolve(library);
        persistMetadata(library.path(), metadata.bytes());
        il2cppClass = -1;
        il2cppImage = -1;
        appendOutput("IL2CPP metadata v" + metadata.version + " — "
                + metadata.typeCount() + " types, "
                + metadata.imageCount() + " images");
        buildChips();
        selectTab(TAB_IL2CPP);
    }

    private void onAppPicked(ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK) return;
        Intent data = result.getData();
        if (data == null) return;
        String apk = data.getStringExtra(AppPickerActivity.EXTRA_APK);
        String entry = data.getStringExtra(AppPickerActivity.EXTRA_ENTRY);
        if (apk == null || entry == null) return;
        if (pickingOldApp) {
            pickingOldApp = false;
            loadOldAppLibrary(apk, entry, data.getStringExtra(AppPickerActivity.EXTRA_TITLE));
            return;
        }
        openAppLibrary(apk, entry, data.getStringExtra(AppPickerActivity.EXTRA_TITLE),
                data.getStringExtra(AppPickerActivity.EXTRA_PACKAGE));
    }

    private void openAppLibrary(String apk, String entry, String title, String packageName) {
        setBusy(true);
        new Thread(() -> {
            try {
                byte[] data;
                byte[] metadata = null;
                ZipFile zip = new ZipFile(new File(apk));
                try {
                    ZipEntry item = zip.getEntry(entry);
                    if (item == null) throw new Exception(getString(R.string.no_libs));
                    try (InputStream input = zip.getInputStream(item)) {
                        data = readStream(input);
                    }
                    if (entry.endsWith("libil2cpp.so")) {
                        for (String candidate : METADATA_ENTRIES) {
                            ZipEntry metaEntry = zip.getEntry(candidate);
                            if (metaEntry == null) continue;
                            try (InputStream input = zip.getInputStream(metaEntry)) {
                                metadata = readStream(input);
                            }
                            break;
                        }
                    }
                } finally {
                    zip.close();
                }
                if (data.length == 0) throw new Exception("empty");
                String name = entry;
                int slash = name.lastIndexOf('/');
                if (slash >= 0) name = name.substring(slash + 1);
                String label = title == null || title.isEmpty() ? name : title;
                Uri uri = new Uri.Builder().scheme("app").authority("local")
                        .appendQueryParameter("apk", apk)
                        .appendQueryParameter("entry", entry)
                        .appendQueryParameter("title", label)
                        .appendQueryParameter("package", packageName == null ? "" : packageName)
                        .build();
                byte[] loaded = data;
                byte[] loadedMetadata = metadata;
                String libraryName = label;
                String archiveLabel = new File(apk).getName();
                runOnUiThread(() -> {
                    setBusy(false);
                    openLibrary(libraryName, loaded, uri, loadedMetadata,
                            null, apk, entry, archiveLabel);
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false);
                    appendOutput(getString(R.string.cannot_open) + " " + error.getMessage());
                });
            }
        }).start();
    }

    private void onDocumentPicked(Uri uri) {
        if (uri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
        }
        loadUri(uri);
    }

    private void loadUri(Uri uri) {
        if ("app".equals(uri.getScheme())) {
            String apk = uri.getQueryParameter("apk");
            String entry = uri.getQueryParameter("entry");
            String title = uri.getQueryParameter("title");
            String packageName = uri.getQueryParameter("package");
            if (apk == null || entry == null) {
                appendOutput(getString(R.string.cannot_open));
                return;
            }
            openAppLibrary(apk, entry, title, packageName);
            return;
        }
        setBusy(true);
        String name = displayNameOf(uri);
        new Thread(() -> {
            try {
                byte[] data = readUri(uri);
                if (data.length == 0) throw new Exception("empty");
                if (data.length > MAX_FILE_BYTES) throw new Exception("file too large");
                if (isMetadata(data)) {
                    if (library == null) throw new Exception("open a library first");
                    Metadata metadata = new Metadata(data);
                    runOnUiThread(() -> {
                        setBusy(false);
                        applyMetadata(metadata);
                    });
                    return;
                }
                if (isZip(data)) {
                    List<ZipLibrary> entries = readZipLibraries(data);
                    if (entries.isEmpty()) {
                        throw new Exception(getString(R.string.no_libs));
                    }
                    runOnUiThread(() -> chooseZipLibrary(uri, name, entries, data));
                    return;
                }
                runOnUiThread(() -> {
                    setBusy(false);
                    openLibrary(name, data, uri);
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false);
                    appendOutput(getString(R.string.cannot_open) + " " + error.getMessage());
                });
            }
        }).start();
    }

    private void chooseZipLibrary(Uri uri, String name, List<ZipLibrary> entries,
                                  byte[] archiveBytes) {
        setBusy(false);
        if (entries.size() == 1) {
            openLibrary(name, entries.get(0).data, uri, null,
                    archiveBytes, null, entries.get(0).name, name);
            return;
        }
        String[] labels = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) labels[i] = entries.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setItems(labels, (dialog, which) ->
                        openLibrary(name, entries.get(which).data, uri, null,
                                archiveBytes, null, entries.get(which).name, name))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openLibrary(String name, byte[] data, Uri uri) {
        openLibrary(name, data, uri, null, null, null, null, null);
    }

    private void openLibrary(String name, byte[] data, Uri uri, byte[] metadataBytes,
                             byte[] archiveBytes, String archivePath,
                             String archiveEntryName, String archiveLabel) {
        setBusy(true);
        new Thread(() -> {
            try {
                long started = System.nanoTime();
                Library loaded = new Library(name, uri.toString(), data);
                byte[] attached = metadataBytes;
                if (attached == null) {
                    attached = readPersistedMetadata(uri.toString());
                } else {
                    persistMetadata(uri.toString(), attached);
                }
                if (attached != null) {
                    try {
                        loaded.setMetadata(new Metadata(attached));
                        Il2CppResolver.resolve(loaded);
                    } catch (Throwable ignored) {
                        // The library still opens; the IL2CPP tab reports none.
                    }
                }
                long millis = (System.nanoTime() - started) / 1_000_000;
                runOnUiThread(() -> {
                    setBusy(false);
                    archiveSource = archiveBytes;
                    archiveSourcePath = archivePath;
                    archiveEntry = archiveEntryName;
                    archiveName = archiveLabel;
                    installLibrary(loaded, uri, millis);
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false);
                    appendOutput("Could not parse ELF: " + error.getMessage());
                });
            }
        }).start();
    }

    private void installLibrary(Library loaded, Uri uri, long millis) {
        library = loaded;
        backStack.clear();
        bookmarks.clear();
        restoreNotes(loaded);
        xrefs.clear();
        xrefTarget = -1;
        il2cppClass = -1;
        il2cppImage = -1;
        diffOld = null;
        diffOldName = "";
        diffItems.clear();
        selectedRow = -1;
        filter.setText("");
        anchor = library.entryAddress();
        cursorAddress = anchor;
        if (library.functionAt(cursorAddress) == null && !library.functions().isEmpty()) {
            anchor = library.functions().get(0).start;
            cursorAddress = anchor;
        }
        band.setLibrary(library);
        band.setCursor(cursorAddress);
        remember(uri, library.displayName());
        showHome(false);
        tab = TAB_VIEW;
        TabLayout.Tab first = tabs.getTabAt(0);
        if (tabs.getSelectedTabPosition() != 0 && first != null) {
            first.select();
        } else {
            onTabChanged();
        }
        appendOutput(String.format(Locale.US,
                "Loaded %s — %s, %d functions, %d strings, %d imports in %d ms",
                library.displayName(), library.architecture(),
                library.functions().size(), library.strings().size(),
                library.imports().size(), millis));
        appendOutput("Functions: " + library.functions().size()
                + "\nStrings: " + library.strings().size()
                + "\nThe initial autoanalysis has been finished ("
                + String.format(Locale.US, "%.3f", millis / 1000.0) + "s)");
        updateStatus();
    }

    private void setBusy(boolean busy) {
        progressOverlay.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private String displayNameOf(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(
                        android.provider.OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    String shown = cursor.getString(column);
                    if (shown != null && !shown.isEmpty()) return shown;
                }
            }
        } catch (Exception ignored) {
        }
        String name = uri.getLastPathSegment();
        if (name == null || name.isEmpty()) name = uri.toString();
        int slash = name.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < name.length()) name = name.substring(slash + 1);
        return name;
    }

    private byte[] readUri(Uri uri) throws Exception {
        String scheme = uri.getScheme();
        if ("file".equals(scheme)) {
            try (InputStream input = new FileInputStream(uri.getPath())) {
                return readStream(input);
            }
        }
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new Exception("no stream");
            return readStream(input);
        }
    }

    private byte[] readStream(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream(1 << 16);
        byte[] buffer = new byte[1 << 16];
        int count;
        while ((count = input.read(buffer)) > 0) {
            output.write(buffer, 0, count);
            if (output.size() > MAX_FILE_BYTES) throw new Exception("file too large");
        }
        return output.toByteArray();
    }

    private static boolean isZip(byte[] data) {
        return data.length >= 4 && data[0] == 'P' && data[1] == 'K';
    }

    private static boolean isMetadata(byte[] data) {
        return data.length >= 8
                && (data[0] & 0xff) == 0xAF
                && (data[1] & 0xff) == 0x1B
                && (data[2] & 0xff) == 0xB1
                && (data[3] & 0xff) == 0xFA;
    }

    private static final class ZipLibrary {
        final String name;
        final byte[] data;

        ZipLibrary(String name, byte[] data) {
            this.name = name;
            this.data = data;
        }
    }

    private List<ZipLibrary> readZipLibraries(byte[] data) throws Exception {
        List<ZipLibrary> all = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            byte[] buffer = new byte[1 << 16];
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (!name.startsWith("lib/") || !name.endsWith(".so")) continue;
                ByteArrayOutputStream output = new ByteArrayOutputStream(1 << 16);
                int count;
                while ((count = zip.read(buffer)) > 0) {
                    output.write(buffer, 0, count);
                    if (output.size() > MAX_FILE_BYTES) break;
                }
                all.add(new ZipLibrary(name, output.toByteArray()));
            }
        }
        if (all.isEmpty()) return all;
        List<ZipLibrary> preferred = new ArrayList<>();
        for (ZipLibrary entry : all) {
            if (entry.name.contains("arm64-v8a")) preferred.add(entry);
        }
        if (preferred.isEmpty()) {
            for (ZipLibrary entry : all) {
                if (entry.name.contains("armeabi-v7a")) preferred.add(entry);
            }
        }
        if (preferred.isEmpty()) preferred.addAll(all);
        Collections.sort(preferred, (a, b) -> Integer.compare(b.data.length, a.data.length));
        return preferred;
    }

    // ------------------------------------------------------------------ listing

    private void wireList() {
        list.setOnItemClickListener((parent, view, position, id) -> onRowClick(position));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            Row row = rowAt(position);
            if (row != null && row.address >= 0) {
                selectedRow = position;
                cursorAddress = row.address;
                adapter.setSelected(position);
                updateStatus();
                showEditDialog();
                return true;
            }
            return false;
        });
        filter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable text) {
                filterText = text.toString().trim();
                if (tab == TAB_VIEW) {
                    // Disassembly scans are expensive; settle the keyboard first.
                    handler.removeCallbacksAndMessages(null);
                    handler.postDelayed(MainActivity.this::rebuild, 300);
                } else {
                    if (tab == TAB_SEARCH) return;
                    rebuild();
                }
            }
        });
    }

    private Row rowAt(int position) {
        if (tab == TAB_HEX) {
            long offset = (long) position * 8;
            Row row = new Row(Ui.hexRow(this, library == null
                    ? new byte[0] : library.originalBytes(), offset, 8), offset);
            row.fileOffset = offset;
            return row;
        }
        return position >= 0 && position < rows.size() ? rows.get(position) : null;
    }

    private void onRowClick(int position) {
        if (library == null) return;
        Row row = rowAt(position);
        if (row == null) return;
        if (tab == TAB_DIFF) {
            if (row.typeIndex == 1000 || row.typeIndex == 1002) {
                pickOldFile();
            } else if (row.typeIndex == 1001) {
                pickOldApp();
            } else if (row.typeIndex == 1003) {
                copyNotesFromOld();
            } else if (row.address >= 0) {
                navigateTo(row.address, true);
            }
            return;
        }
        if (tab == TAB_IL2CPP) {
            if (row.typeIndex == -2) {
                il2cppClass = -1;
                rebuild();
            } else if (row.typeIndex == -3) {
                pickMetadata();
            } else if (row.typeIndex >= 0) {
                il2cppClass = row.typeIndex;
                if (!filterText.isEmpty()) {
                    filter.setText("");
                } else {
                    rebuild();
                }
                list.setSelection(0);
            } else if (row.address > 0) {
                showHookDialog(row.address);
            }
            return;
        }
        if (tab == TAB_VIEW || tab == TAB_HEX) {
            if (position == selectedRow) {
                followRow(row);
            } else {
                selectedRow = position;
                adapter.setSelected(position);
                long address = row.address;
                if (tab == TAB_HEX) address = library.elf().fileToVirtual(row.fileOffset);
                if (address >= 0) {
                    cursorAddress = address;
                    band.setCursor(cursorAddress);
                    updateStatus();
                }
            }
            return;
        }
        if (tab == TAB_SEARCH && searchMode == 2) {
            long address = row.address;
            if (address >= 0) navigateTo(address, true);
            return;
        }
        if (row.address >= 0) navigateTo(row.address, true);
    }

    private void followRow(Row row) {
        if (tab == TAB_HEX) {
            long virtual = library.elf().fileToVirtual(row.fileOffset);
            if (virtual >= 0) navigateTo(virtual, true);
            return;
        }
        Function function = functionAt(row.address);
        if (function == null) return;
        Instruction instruction = library.disassembler().at(row.address, function.thumb);
        if (instruction == null) return;
        if (instruction.branchTarget >= 0) {
            navigateTo(instruction.branchTarget, true);
        }
    }

    private void stepSelection(int delta) {
        if (rows.isEmpty()) return;
        int next = selectedRow + delta;
        if (next < 0) next = 0;
        if (next >= rows.size()) next = rows.size() - 1;
        selectedRow = next;
        adapter.setSelected(next);
        cursorAddress = rows.get(next).address;
        band.setCursor(cursorAddress);
        updateStatus();
        list.setSelection(next);
    }

    private void rebuild() {
        if (library == null) return;
        generation++;
        selectedRow = -1;
        adapter.setSelected(-1);
        switch (tab) {
            case TAB_VIEW:
                buildView();
                break;
            case TAB_PSEUDO:
                buildPseudocode();
                break;
            case TAB_GRAPH:
                buildGraph();
                break;
            case TAB_HEX:
                buildHex();
                break;
            case TAB_FUNCTIONS:
                buildFunctions();
                break;
            case TAB_STRINGS:
                buildStrings();
                break;
            case TAB_NAMES:
                buildNames();
                break;
            case TAB_IMPORTS:
                buildImports();
                break;
            case TAB_IL2CPP:
                buildIl2Cpp();
                break;
            case TAB_XREFS:
                buildXrefs();
                break;
            case TAB_SEARCH:
                buildSearchIntro();
                break;
            case TAB_SEGMENTS:
                buildSegments();
                break;
            case TAB_INFO:
                buildInfo();
                break;
            case TAB_NOTES:
                buildNotes();
                break;
            case TAB_DIFF:
                buildDiff();
                break;
            case TAB_RELOCS:
                buildRelocations();
                break;
        }
    }

    private void setRows(List<Row> fresh) {
        List<Row> copy = new ArrayList<>(fresh);
        rows.clear();
        rows.addAll(copy);
        selectedRow = -1;
        adapter.setSelected(-1);
        adapter.setSource(new ListSource(rows));
        updateStatus();
    }

    private void buildView() {
        rows.clear();
        Function function = currentFunction();
        if (function == null) {
            rows.add(new Row(info(getString(R.string.no_function), R.color.ab_dim), -1));
            setRows(rows);
            return;
        }
        int limit = (int) Math.min(MAX_LIST_ROWS,
                Math.max(2, (function.end - function.start) / 2 + 4));
        if (!filterText.isEmpty()) {
            buildDisasmSearch(function, limit);
            return;
        }
        SpannableStringBuilder header = new SpannableStringBuilder();
        Ui.append(header, library.nameOf(function), Ui.color(this, R.color.ab_name));
        Ui.append(header, "  " + Ui.address(function.start) + " .. " + Ui.address(function.end),
                Ui.color(this, R.color.ab_dim));
        rows.add(new Row(header, function.start));

        List<Instruction> instructions = library.disassembler()
                .decode(function.start, limit, function.thumb);
        for (Instruction instruction : instructions) {
            if (instruction.address >= function.end) break;
            rows.add(new Row(Ui.disassembly(this, library, function, instruction),
                    instruction.address));
        }
        setRows(rows);
        scrollToAddress(cursorAddress);
    }

    private void buildDisasmSearch(Function function, int limit) {
        String needle = filterText.toLowerCase(Locale.US);
        long addressNeedle = -1;
        try {
            String text = needle.startsWith("0x") ? needle.substring(2) : needle;
            addressNeedle = Long.parseUnsignedLong(text, 16);
        } catch (NumberFormatException ignored) {
        }
        List<Row> found = new ArrayList<>();
        for (Function candidate : library.functions()) {
            if (found.size() >= MAX_SEARCH_ROWS) break;
            List<Instruction> instructions = library.disassembler().decode(
                    candidate.start, Math.min(limit, MAX_SEARCH_ROWS), candidate.thumb);
            for (Instruction instruction : instructions) {
                if (instruction.address >= candidate.end) break;
                String text = instruction.text().toLowerCase(Locale.US);
                boolean match = text.contains(needle)
                        || (addressNeedle >= 0 && instruction.address == addressNeedle);
                if (!match) continue;
                found.add(new Row(Ui.disassembly(this, library, candidate, instruction),
                        instruction.address));
                if (found.size() >= MAX_SEARCH_ROWS) break;
            }
        }
        if (found.isEmpty()) found.add(new Row(info(getString(R.string.not_found),
                R.color.ab_dim), -1));
        setRows(found);
        if (!found.isEmpty() && found.get(0).address >= 0) {
            cursorAddress = found.get(0).address;
            band.setCursor(cursorAddress);
        }
    }

    private void buildPseudocode() {
        Function function = currentFunction();
        if (function == null) {
            setRows(Collections.singletonList(
                    new Row(info(getString(R.string.no_function), R.color.ab_dim), -1)));
            return;
        }
        if (!library.isArm64()) {
            setRows(Collections.singletonList(
                    new Row(info(getString(R.string.pseudo_arm64), R.color.ab_dim),
                            function.start)));
            return;
        }
        String source;
        try {
            source = Pseudocode.generate(library, function);
        } catch (Throwable error) {
            source = "// pseudocode failed: " + error;
        }
        List<Row> built = new ArrayList<>();
        String[] lines = source.split("\n", -1);
        for (String line : lines) {
            built.add(new Row(line, function.start));
            if (built.size() >= MAX_LIST_ROWS) break;
        }
        setRows(built);
        list.setSelection(0);
    }

    private void buildGraph() {
        Function function = currentFunction();
        graph.setLibrary(library);
        graph.setFunction(function);
        graph.setCallsMode(graphMode == 1);
        adapter.setSource(new ListSource(new ArrayList<>()));
        updateStatus();
    }

    private void buildHex() {
        if (library == null) return;
        long bytes = library.originalBytes().length;
        final int count = (int) Math.min(MAX_LIST_ROWS * 8L, bytes) / 8 + 1;
        adapter.setSource(new LineAdapter.Source() {
            @Override
            public int count() {
                return count;
            }

            @Override
            public CharSequence line(int index) {
                return Ui.hexRow(MainActivity.this, library.originalBytes(),
                        (long) index * 8, 8);
            }

            @Override
            public long addressAt(int index) {
                return (long) index * 8;
            }
        });
        selectedRow = -1;
        if (cursorAddress >= 0) {
            long offset = library.elf().virtualToFile(cursorAddress);
            if (offset >= 0) {
                int position = (int) (offset / 8);
                if (position < count) list.setSelection(position);
            }
        }
    }

    private void buildFunctions() {
        List<Row> built = new ArrayList<>();
        String needle = filterText.toLowerCase(Locale.US);
        for (Function function : library.functions()) {
            String name = library.nameOf(function);
            if (!needle.isEmpty() && !name.toLowerCase(Locale.US).contains(needle)) continue;
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, name, Ui.color(this, function.exported
                    ? R.color.ab_name : R.color.ab_text));
            Ui.append(text, "\n  " + Ui.address(function.start)
                            + "  len " + Long.toHexString(function.size()),
                    Ui.color(this, R.color.ab_dim));
            built.add(new Row(text, function.start));
            if (built.size() >= MAX_LIST_ROWS) break;
        }
        if (built.isEmpty()) built.add(new Row(info(getString(R.string.not_found),
                R.color.ab_dim), -1));
        setRows(built);
    }

    private void buildStrings() {
        List<Row> built = new ArrayList<>();
        String needle = filterText.toLowerCase(Locale.US);
        for (StringItem item : library.strings()) {
            if (!needle.isEmpty() && !item.text.toLowerCase(Locale.US).contains(needle)) {
                continue;
            }
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, Ui.address(item.address) + "  ",
                    Ui.color(this, R.color.ab_address));
            Ui.append(text, "\"" + Ui.escape(item.text) + "\"",
                    Ui.color(this, R.color.ab_string));
            built.add(new Row(text, item.address));
            if (built.size() >= MAX_LIST_ROWS) break;
        }
        if (built.isEmpty()) built.add(new Row(info(getString(R.string.not_found),
                R.color.ab_dim), -1));
        setRows(built);
    }

    private void buildNames() {
        List<Row> built = new ArrayList<>();
        String needle = filterText.toLowerCase(Locale.US);
        for (ElfSymbol symbol : library.elf().symbols()) {
            if (symbol.isUndefined()) continue;
            if (symbol.isFunction() && symbol.name.isEmpty()) continue;
            if (!symbol.isFunction() && !symbol.isObject()) continue;
            if (symbol.name.isEmpty()) continue;
            if (!needle.isEmpty() && !symbol.name.toLowerCase(Locale.US).contains(needle)) {
                continue;
            }
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, symbol.name, Ui.color(this, symbol.binding == ElfSymbol.BIND_LOCAL
                    ? R.color.ab_text : R.color.ab_name));
            String detail = "\n  " + Ui.address(symbol.address()) + "  "
                    + symbol.typeName().toLowerCase(Locale.US);
            if (symbol.size > 0) detail += "  size " + Long.toHexString(symbol.size);
            Ui.append(text, detail, Ui.color(this, R.color.ab_dim));
            built.add(new Row(text, symbol.address()));
            if (built.size() >= MAX_LIST_ROWS) break;
        }
        if (built.isEmpty()) built.add(new Row(info(getString(R.string.not_found),
                R.color.ab_dim), -1));
        setRows(built);
    }

    private void buildImports() {
        List<Row> built = new ArrayList<>();
        String needle = filterText.toLowerCase(Locale.US);
        for (ElfSymbol symbol : library.imports()) {
            if (!needle.isEmpty() && !symbol.name.toLowerCase(Locale.US).contains(needle)) {
                continue;
            }
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, Demangler.display(symbol.name), Ui.color(this, R.color.ab_name));
            Ui.append(text, "\n  import  " + symbol.bindingName().toLowerCase(Locale.US),
                    Ui.color(this, R.color.ab_dim));
            built.add(new Row(text, -1));
            if (built.size() >= MAX_LIST_ROWS) break;
        }
        if (built.isEmpty()) built.add(new Row(info(getString(R.string.not_found),
                R.color.ab_dim), -1));
        setRows(built);
    }

    private void buildRelocations() {
        List<Row> built = new ArrayList<>();
        String needle = filterText.toLowerCase(Locale.US);
        for (ElfRelocation relocation : library.relocations()) {
            String type = relocation.typeName(library.elf().machine);
            String symbol = relocation.symbol.isEmpty()
                    ? "" : Demangler.display(relocation.symbol);
            String haystack = (type + " " + symbol + " " + relocation.sectionName)
                    .toLowerCase(Locale.US);
            if (!needle.isEmpty() && !haystack.contains(needle)) continue;
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, Ui.address(relocation.address) + "  ",
                    Ui.color(this, R.color.ab_address));
            Ui.append(text, Ui.pad(type, 12), Ui.color(this, R.color.ab_keyword));
            if (!symbol.isEmpty()) {
                Ui.append(text, "  " + symbol, Ui.color(this, R.color.ab_name));
            }
            String detail = relocation.sectionName;
            if (relocation.hasAddend) {
                detail += String.format(Locale.US, "  addend %X", relocation.addend);
            }
            if (relocation.dynamic) detail += "  dynamic";
            Ui.append(text, "\n  " + detail, Ui.color(this, R.color.ab_dim));
            built.add(new Row(text, relocation.address));
            if (built.size() >= MAX_LIST_ROWS) break;
        }
        if (built.isEmpty()) built.add(new Row(info(getString(R.string.not_found),
                R.color.ab_dim), -1));
        setRows(built);
    }

    private void buildIl2Cpp() {
        Metadata metadata = library.metadata();
        if (metadata == null) {
            String message = getString(R.string.no_il2cpp);
            Row empty = new Row(info(message, R.color.ab_dim), -1);
            if (filterText.isEmpty()) empty.typeIndex = -3;
            setRows(Collections.singletonList(empty));
            return;
        }
        if (il2cppClass >= 0) {
            buildIl2CppDetail(metadata, il2cppClass);
            return;
        }
        List<Row> built = new ArrayList<>();
        String needle = filterText.toLowerCase(Locale.US);
        String image = il2cppImage >= 0 ? metadata.imageName(il2cppImage) : null;
        for (Metadata.Type type : metadata.types()) {
            if (image != null && !image.equals(type.assembly)) continue;
            String declaration = type.declaration();
            if (!needle.isEmpty()
                    && !declaration.toLowerCase(Locale.US).contains(needle)
                    && !type.fullName().toLowerCase(Locale.US).contains(needle)) {
                continue;
            }
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, declaration, Ui.color(this, R.color.ab_text));
            String container = type.assembly.isEmpty() ? type.namespace() : type.assembly;
            Ui.append(text, "\n  " + (container.isEmpty() ? "?" : container)
                            + " · " + getString(R.string.type_counts,
                            type.fieldCount, type.methodCount),
                    Ui.color(this, R.color.ab_dim));
            Row row = new Row(text, -1);
            row.typeIndex = type.index;
            built.add(row);
            if (built.size() >= MAX_LIST_ROWS) break;
        }
        if (built.isEmpty()) {
            built.add(new Row(info(getString(R.string.not_found),
                    R.color.ab_dim), -1));
        }
        setRows(built);
        if (filterText.isEmpty()) list.setSelection(0);
    }

    private void buildIl2CppDetail(Metadata metadata, int classIndex) {
        Metadata.Type type = metadata.type(classIndex);
        if (type == null) {
            il2cppClass = -1;
            buildIl2Cpp();
            return;
        }
        List<Row> built = new ArrayList<>();
        SpannableStringBuilder head = new SpannableStringBuilder();
        Ui.append(head, getString(R.string.all_types) + "\n",
                Ui.color(this, R.color.ab_mnemonic));
        Ui.append(head, "// " + type.fullName() + "\n",
                Ui.color(this, R.color.ab_comment));
        Ui.append(head, type.declaration(), Ui.color(this, R.color.ab_text));
        Row back = new Row(head, -1);
        back.typeIndex = -2;
        built.add(back);
        for (Metadata.Field field : type.fields()) {
            SpannableStringBuilder text = new SpannableStringBuilder();
            String offset = field.offset < 0 ? "?" : "0x"
                    + Integer.toHexString(field.offset).toUpperCase(Locale.US);
            Ui.append(text, Ui.pad(offset, 8) + " ", Ui.color(this, R.color.ab_number));
            Ui.append(text, field.typeName + " ", Ui.color(this, R.color.ab_keyword));
            Ui.append(text, field.name + ";", Ui.color(this, R.color.ab_text));
            built.add(new Row(text, -1));
            if (built.size() >= MAX_LIST_ROWS) break;
        }
        for (Metadata.Method method : type.methods()) {
            if (built.size() >= MAX_LIST_ROWS) break;
            SpannableStringBuilder text = new SpannableStringBuilder();
            if (method.address <= 0) {
                Ui.append(text, getString(R.string.no_code) + "\n",
                        Ui.color(this, R.color.ab_comment));
            } else {
                long file = library.elf().virtualToFile(method.address);
                Ui.append(text, "// RVA 0x" + Long.toHexString(method.address)
                                + "  Offset 0x" + Long.toHexString(file) + "\n",
                        Ui.color(this, R.color.ab_comment));
            }
            Ui.append(text, method.signature, Ui.color(this, R.color.ab_text));
            built.add(new Row(text, method.address > 0 ? method.address : -1));
        }
        setRows(built);
        list.setSelection(0);
    }

    private void buildXrefs() {
        if (xrefTarget < 0) {
            setRows(Collections.singletonList(
                    new Row(info(getString(R.string.xref_hint), R.color.ab_dim), -1)));
            return;
        }
        List<Row> built = new ArrayList<>();
        String name = nameOf(xrefTarget);
        SpannableStringBuilder header = new SpannableStringBuilder();
        Ui.append(header, getString(R.string.xref_title, name) + "\n",
                Ui.color(this, R.color.ab_name));
        Ui.append(header, getString(xrefs.isEmpty()
                ? R.string.xref_none : R.string.xref_columns), Ui.color(this, R.color.ab_dim));
        built.add(new Row(header, xrefTarget));
        for (long address : xrefs) {
            Function function = functionAt(address);
            Instruction instruction = function == null ? null
                    : library.disassembler().at(address, function.thumb);
            if (instruction == null) continue;
            String type = instruction.call ? "p"
                    : instruction.branch ? "j"
                    : instruction.mnemonic.startsWith("ldr") ? "r" : "o";
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, (address < xrefTarget ? "Up    " : "Down  ") + type + "    ",
                    Ui.color(this, R.color.ab_keyword));
            Ui.append(text, Ui.address(address) + "  ",
                    Ui.color(this, R.color.ab_address));
            String user = library.commentAt(address);
            Ui.append(text, (user == null ? "?" : user) + "\n      "
                            + instruction.text(),
                    Ui.color(this, R.color.ab_text));
            built.add(new Row(text, address));
        }
        setRows(built);
    }

    private void buildSearchIntro() {
        String query = filterText;
        if (query.isEmpty()) {
            setRows(Collections.singletonList(new Row(
                    info(getString(R.string.search_help), R.color.ab_dim), -1)));
            return;
        }
        runSearch();
    }

    private void buildSegments() {
        List<Row> built = new ArrayList<>();
        String needle = filterText.toLowerCase(Locale.US);
        for (ElfSegment segment : library.elf().segments()) {
            String type = segment.type == ElfSegment.TYPE_LOAD ? "LOAD"
                    : segment.type == ElfSegment.TYPE_DYNAMIC ? "DYNAMIC"
                    : segment.type == ElfSegment.TYPE_NOTE ? "NOTE"
                    : String.format(Locale.US, "%08X", segment.type);
            String line = type + "  " + segment.permissions();
            if (!needle.isEmpty() && !line.toLowerCase(Locale.US).contains(needle)) continue;
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, Ui.pad(type, 7), Ui.color(this, R.color.ab_keyword));
            Ui.append(text, Ui.address(segment.virtualAddress) + "  ",
                    Ui.color(this, R.color.ab_address));
            Ui.append(text, String.format(Locale.US, "file %X  mem %X  %s",
                            segment.fileSize, segment.memorySize, segment.permissions()),
                    Ui.color(this, R.color.ab_dim));
            built.add(new Row(text, segment.virtualAddress));
        }
        if (built.isEmpty()) built.add(new Row(info(getString(R.string.not_found),
                R.color.ab_dim), -1));
        setRows(built);
    }

    private void buildInfo() {
        List<Row> built = new ArrayList<>();
        String format = library.elf().is64 ? "ELF64" : "ELF32";
        String kind = library.elf().typeName();
        if (kind.startsWith("shared")) kind = "Shared object (.so / PIE)";
        String processor = library.isArm64() ? "ARM64 (AArch64)"
                : library.elf().machine == dev.droiddisasm.elf.ElfFile.EM_ARM
                ? "ARM32 (AArch32)" : library.architecture();
        String text = "File       : " + library.displayName() + "\n"
                + "Size       : " + library.originalBytes().length + " bytes\n"
                + "Format     : " + format + ", " + kind + "\n"
                + "Processor  : " + processor + "\n"
                + "Entry      : 0x" + Long.toHexString(library.entryAddress()).toUpperCase(Locale.US) + "\n"
                + "Segments   : " + library.elf().segments().size() + "\n"
                + "Functions  : " + library.functions().size() + "\n"
                + "Classes    : " + (library.metadata() == null
                ? 0 : library.metadata().typeCount()) + "\n"
                + "Imports    : " + library.imports().size() + "\n"
                + "Relocs     : " + library.relocations().size() + "\n"
                + "Strings    : " + library.strings().size() + "\n"
                + "IL2CPP     : " + (library.metadata() == null
                ? getString(R.string.info_none)
                : "v" + library.metadata().version + ", "
                + library.metadata().typeCount() + " types");
        built.add(new Row(text, -1));
        setRows(built);
    }

    private void buildNotes() {
        List<Row> built = new ArrayList<>();
        String needle = filterText.toLowerCase(Locale.US);
        if (library.userNames().isEmpty() && library.comments().isEmpty()
                && bookmarks.isEmpty() && library.patches().isEmpty()) {
            setRows(Collections.singletonList(
                    new Row(info(getString(R.string.notes_empty), R.color.ab_dim), -1)));
            return;
        }
        if (!bookmarks.isEmpty()) built.add(new Row(sectionTitle(getString(
                R.string.notes_bookmarks)), -1));
        for (long bookmark : bookmarks) {
            built.add(new Row(simpleRow(bookmark, nameOf(bookmark), R.color.ab_address), bookmark));
        }
        if (!library.patches().isEmpty()) built.add(new Row(sectionTitle(getString(
                R.string.notes_patches)), -1));
        for (var entry : library.patches().entrySet()) {
            if (!needle.isEmpty()
                    && !entry.getValue().label.toLowerCase(Locale.US).contains(needle)) continue;
            built.add(new Row(simpleRow(entry.getKey(),
                    entry.getValue().label + "  " + bytesText(entry.getValue().after),
                    R.color.ab_comment), entry.getKey()));
        }
        if (!library.userNames().isEmpty()) built.add(new Row(sectionTitle(getString(
                R.string.notes_names)), -1));
        for (var entry : library.userNames().entrySet()) {
            if (!needle.isEmpty()
                    && !entry.getValue().toLowerCase(Locale.US).contains(needle)) continue;
            built.add(new Row(simpleRow(entry.getKey(), entry.getValue(),
                    R.color.ab_name), entry.getKey()));
        }
        if (!library.comments().isEmpty()) built.add(new Row(sectionTitle(getString(
                R.string.notes_comments)), -1));
        for (var entry : library.comments().entrySet()) {
            if (!needle.isEmpty()
                    && !entry.getValue().toLowerCase(Locale.US).contains(needle)) continue;
            built.add(new Row(simpleRow(entry.getKey(), entry.getValue(),
                    R.color.ab_comment), entry.getKey()));
        }
        setRows(built);
    }

    private CharSequence sectionTitle(String title) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        Ui.append(text, title, Ui.color(this, R.color.ab_header));
        return text;
    }

    private CharSequence simpleRow(long address, String text, int color) {
        SpannableStringBuilder builder = new SpannableStringBuilder();
        Ui.append(builder, Ui.address(address) + "  ", Ui.color(this, R.color.ab_address));
        Ui.append(builder, text, Ui.color(this, color));
        return builder;
    }

    private void buildDiff() {
        if (library == null) return;
        List<Row> built = new ArrayList<>();
        if (diffOld == null) {
            SpannableStringBuilder help = new SpannableStringBuilder();
            Ui.append(help, getString(R.string.diff_help), Ui.color(this, R.color.ab_dim));
            built.add(new Row(help, -1));
            built.add(diffAction(getString(R.string.diff_file), 1000));
            built.add(diffAction(getString(R.string.diff_app), 1001));
            setRows(built);
            return;
        }
        SpannableStringBuilder head = new SpannableStringBuilder();
        Ui.append(head, getString(R.string.diff_title, diffOldName, library.displayName())
                + "\n", Ui.color(this, R.color.ab_name));
        Ui.append(head, getString(R.string.diff_counts, diffChanged, diffAdded,
                diffRemoved, diffMoved, diffSame), Ui.color(this, R.color.ab_dim));
        built.add(new Row(head, -1));
        built.add(diffAction(getString(R.string.diff_again), 1002));
        built.add(diffAction(getString(R.string.diff_carry), 1003));
        String needle = filterText.toLowerCase(Locale.US);
        int limit = 2000;
        for (DiffItem item : diffItems) {
            if (item.kind == 0) continue;
            if (diffMode != 0 && item.kind != diffMode) continue;
            if (!needle.isEmpty() && !item.name.toLowerCase(Locale.US).contains(needle)) {
                continue;
            }
            built.add(new Row(diffRow(item), item.newAddress));
            if (--limit <= 0) break;
        }
        setRows(built);
    }

    private Row diffAction(String label, int action) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        Ui.append(text, label, Ui.color(this, R.color.ab_accent));
        Row row = new Row(text, -1);
        row.typeIndex = action;
        return row;
    }

    private CharSequence diffRow(DiffItem item) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        String mark;
        int color;
        switch (item.kind) {
            case 1:
                mark = "~  ";
                color = R.color.ab_keyword;
                break;
            case 2:
                mark = "+  ";
                color = R.color.ab_name;
                break;
            case 3:
                mark = "-  ";
                color = R.color.ab_string;
                break;
            default:
                mark = ">  ";
                color = R.color.ab_address;
                break;
        }
        Ui.append(text, mark, Ui.color(this, color));
        Ui.append(text, item.name, Ui.color(this, R.color.ab_text));
        if (item.kind == 3) {
            Ui.append(text, "\n      old " + Ui.address(item.oldAddress),
                    Ui.color(this, R.color.ab_dim));
        } else if (item.oldAddress >= 0 && item.oldAddress != item.newAddress) {
            Ui.append(text, "\n      " + Ui.address(item.newAddress)
                            + "  was " + Ui.address(item.oldAddress),
                    Ui.color(this, R.color.ab_dim));
        } else if (item.newAddress >= 0) {
            Ui.append(text, "\n      " + Ui.address(item.newAddress),
                    Ui.color(this, R.color.ab_dim));
        }
        return text;
    }

    private void pickOldFile() {
        try {
            openOldDocument.launch(new String[]{"*/*"});
        } catch (Exception error) {
            appendOutput(getString(R.string.cannot_open));
        }
    }

    private void pickOldApp() {
        pickingOldApp = true;
        try {
            pickApps.launch(new Intent(this, AppPickerActivity.class));
        } catch (Exception error) {
            pickingOldApp = false;
            appendOutput(getString(R.string.cannot_open));
        }
    }

    private void onOldDocumentPicked(Uri uri) {
        if (uri == null || library == null) return;
        setBusy(true);
        new Thread(() -> {
            try {
                byte[] data = readUri(uri);
                if (isZip(data)) {
                    List<ZipLibrary> entries = readZipLibraries(data);
                    if (entries.isEmpty()) throw new Exception(getString(R.string.no_libs));
                    data = entries.get(0).data;
                }
                Library old = new Library(displayNameOf(uri), uri.toString(), data);
                runOnUiThread(() -> {
                    setBusy(false);
                    installOldLibrary(old, displayNameOf(uri));
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false);
                    appendOutput(getString(R.string.cannot_open) + " " + error.getMessage());
                });
            }
        }).start();
    }

    private void loadOldAppLibrary(String apk, String entry, String title) {
        setBusy(true);
        new Thread(() -> {
            try {
                byte[] data;
                try (ZipFile zip = new ZipFile(new File(apk))) {
                    ZipEntry item = zip.getEntry(entry);
                    if (item == null) throw new Exception(getString(R.string.no_libs));
                    try (InputStream input = zip.getInputStream(item)) {
                        data = readStream(input);
                    }
                }
                String name = title == null || title.isEmpty() ? entry : title;
                Library old = new Library(name, apk + "!" + entry, data);
                runOnUiThread(() -> {
                    setBusy(false);
                    installOldLibrary(old, name);
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false);
                    appendOutput(getString(R.string.cannot_open) + " " + error.getMessage());
                });
            }
        }).start();
    }

    private void installOldLibrary(Library old, String name) {
        if (library == null) return;
        if (old.elf().machine != library.elf().machine || old.elf().is64 != library.elf().is64) {
            appendOutput(getString(R.string.problem_diff_arch));
            return;
        }
        diffOld = old;
        diffOldName = name;
        diffMode = 0;
        compareLibraries();
        selectTab(TAB_DIFF);
    }

    private void compareLibraries() {
        diffItems.clear();
        diffChanged = 0;
        diffAdded = 0;
        diffRemoved = 0;
        diffMoved = 0;
        diffSame = 0;
        if (diffOld == null) return;

        Map<String, Function> oldByName = new HashMap<>();
        for (Function function : diffOld.functions()) {
            String name = function.displayName();
            if (!name.startsWith("sub_")) oldByName.putIfAbsent(name, function);
        }
        Map<String, Function> oldByHash = new HashMap<>();
        for (Function function : diffOld.functions()) {
            oldByHash.putIfAbsent(hashKey(diffOld, function), function);
        }

        Set<Long> used = new HashSet<>();
        for (Function function : library.functions()) {
            String name = function.displayName();
            Function old = name.startsWith("sub_") ? null : oldByName.get(name);
            if (old != null && used.contains(old.start)) old = null;
            if (old != null) {
                used.add(old.start);
                if (sameCode(old, function)) {
                    diffSame++;
                    diffItems.add(new DiffItem(0, function.start, old.start, name));
                } else {
                    diffChanged++;
                    diffItems.add(new DiffItem(1, function.start, old.start, name));
                }
                continue;
            }
            Function same = oldByHash.get(hashKey(library, function));
            if (same != null && !used.contains(same.start)) {
                used.add(same.start);
                diffMoved++;
                diffItems.add(new DiffItem(4, function.start, same.start, name));
            } else {
                diffAdded++;
                diffItems.add(new DiffItem(2, function.start, -1, name));
            }
        }
        for (Function function : diffOld.functions()) {
            if (used.contains(function.start)) continue;
            diffRemoved++;
            diffItems.add(new DiffItem(3, -1, function.start,
                    function.displayName()));
        }
        appendOutput("Diff: " + diffChanged + " changed, " + diffAdded
                + " added, " + diffRemoved + " removed, " + diffMoved + " moved");
    }

    private boolean sameCode(Function oldFunction, Function newFunction) {
        if (oldFunction.size() != newFunction.size()) return false;
        long limit = Math.min(256, newFunction.size());
        byte[] oldBytes = diffOld.elf().readVirtual(oldFunction.start, (int) limit);
        byte[] newBytes = library.elf().readVirtual(newFunction.start, (int) limit);
        return java.util.Arrays.equals(oldBytes, newBytes);
    }

    private String hashKey(Library source, Function function) {
        long limit = Math.min(256, function.size());
        byte[] bytes = source.elf().readVirtual(function.start, (int) limit);
        return function.size() + ":" + (bytes == null ? 0 : java.util.Arrays.hashCode(bytes));
    }

    private void copyNotesFromOld() {
        if (diffOld == null) return;
        int copied = 0;
        for (DiffItem item : diffItems) {
            if (item.oldAddress < 0 || item.newAddress < 0) continue;
            String name = diffOld.userNames().get(item.oldAddress);
            if (name != null && !name.isEmpty()) {
                library.rename(item.newAddress, name);
                copied++;
            }
            String comment = diffOld.comments().get(item.oldAddress);
            if (comment != null && !comment.isEmpty()) {
                library.setComment(item.newAddress, comment);
                copied++;
            }
        }
        appendOutput(getString(R.string.diff_carried, copied));
        saveNotes();
        rebuild();
    }

    private String buildDiffText() {
        StringBuilder text = new StringBuilder();
        text.append(getString(R.string.diff_title, diffOldName, library.displayName()))
                .append('\n')
                .append(getString(R.string.diff_counts, diffChanged, diffAdded,
                        diffRemoved, diffMoved, diffSame))
                .append("\n\n");
        for (DiffItem item : diffItems) {
            if (item.kind == 0) continue;
            String mark = item.kind == 1 ? "~" : item.kind == 2 ? "+"
                    : item.kind == 3 ? "-" : ">";
            text.append(mark).append(' ').append(item.name);
            if (item.newAddress >= 0) text.append("  new ").append(Ui.address(item.newAddress));
            if (item.oldAddress >= 0) text.append("  old ").append(Ui.address(item.oldAddress));
            text.append('\n');
        }
        return text.toString();
    }

    private CharSequence info(String text, int color) {
        SpannableStringBuilder builder = new SpannableStringBuilder();
        Ui.append(builder, text, Ui.color(this, color));
        return builder;
    }

    private void scrollToAddress(long address) {
        for (int i = rows.size() - 1; i >= 0; i--) {
            if (rows.get(i).address == address) {
                selectedRow = i;
                adapter.setSelected(i);
                list.setSelection(i);
                return;
            }
        }
        if (!rows.isEmpty()) list.setSelection(0);
    }

    // ------------------------------------------------------------------ search

    private void runSearch() {
        if (library == null) return;
        String query = filterText;
        if (query.isEmpty()) {
            buildSearchIntro();
            return;
        }
        int mode = searchMode;
        int ticket = ++generation;
        setBusy(true);
        appendOutput("Search \"" + query + "\"…");
        new Thread(() -> {
            List<Row> found = new ArrayList<>();
            try {
                if (mode == 2) {
                    searchBytes(query, found);
                } else if (mode == 0) {
                    searchNames(query, found);
                } else {
                    searchDisasm(query, found);
                }
            } catch (Throwable error) {
                found.add(new Row(info("Search failed: " + error.getMessage(),
                        R.color.ab_dim), -1));
            }
            runOnUiThread(() -> {
                if (ticket != generation) return;
                setBusy(false);
                if (found.isEmpty()) {
                    found.add(new Row(info(getString(R.string.not_found),
                            R.color.ab_dim), -1));
                }
                setRows(found);
                appendOutput(getString(R.string.search_results, query, countResults(found)));
            });
        }).start();
    }

    private int countResults(List<Row> found) {
        int count = 0;
        for (Row row : found) if (row.address >= 0) count++;
        return count;
    }

    private void searchNames(String query, List<Row> found) {
        String needle = query.toLowerCase(Locale.US);
        for (Function function : library.functions()) {
            String name = library.nameOf(function);
            if (!name.toLowerCase(Locale.US).contains(needle)) continue;
            found.add(new Row(simpleRow(function.start, name + "  (function)",
                    R.color.ab_name), function.start));
            if (found.size() >= MAX_SEARCH_ROWS) return;
        }
        for (ElfSymbol symbol : library.elf().symbols()) {
            if (!symbol.name.toLowerCase(Locale.US).contains(needle)) continue;
            if (symbol.address() == 0) continue;
            found.add(new Row(simpleRow(symbol.address(),
                    symbol.name + "  (" + symbol.typeName().toLowerCase(Locale.US) + ")",
                    R.color.ab_text), symbol.address()));
            if (found.size() >= MAX_SEARCH_ROWS) return;
        }
        for (StringItem item : library.strings()) {
            if (!item.text.toLowerCase(Locale.US).contains(needle)) continue;
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, Ui.address(item.address) + "  ",
                    Ui.color(this, R.color.ab_address));
            Ui.append(text, "\"" + Ui.escape(item.text) + "\"",
                    Ui.color(this, R.color.ab_string));
            found.add(new Row(text, item.address));
            if (found.size() >= MAX_SEARCH_ROWS) return;
        }
    }

    private void searchDisasm(String query, List<Row> found) {
        String needle = query.toLowerCase(Locale.US);
        for (Function function : library.functions()) {
            List<Instruction> instructions = library.disassembler()
                    .decode(function.start, 40_000, function.thumb);
            for (Instruction instruction : instructions) {
                if (instruction.address >= function.end) break;
                if (!instruction.text().toLowerCase(Locale.US).contains(needle)) continue;
                found.add(new Row(Ui.disassembly(this, library, function, instruction),
                        instruction.address));
                if (found.size() >= MAX_SEARCH_ROWS) return;
            }
        }
    }

    private void searchBytes(String query, List<Row> found) {
        byte[] pattern = parsePattern(query);
        if (pattern == null) {
            found.add(new Row(info(getString(R.string.bad_pattern),
                    R.color.ab_dim), -1));
            return;
        }
        byte[] mask = parseMask(query);
        byte[] data = library.originalBytes();
        for (int offset = 0; offset + pattern.length <= data.length; offset++) {
            boolean match = true;
            for (int i = 0; i < pattern.length; i++) {
                if (mask[i] != 0 && data[offset + i] != pattern[i]) {
                    match = false;
                    break;
                }
            }
            if (!match) continue;
            long virtual = library.elf().fileToVirtual(offset);
            long address = virtual >= 0 ? virtual : offset;
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, Ui.address(address) + "  ",
                    Ui.color(this, R.color.ab_address));
            StringBuilder dump = new StringBuilder();
            for (int i = 0; i < Math.min(12, data.length - offset); i++) {
                dump.append(String.format(Locale.US, "%02X ", data[offset + i] & 0xff));
            }
            Ui.append(text, dump.toString(), Ui.color(this, R.color.ab_text));
            found.add(new Row(text, address));
            if (found.size() >= MAX_SEARCH_ROWS) return;
        }
    }

    private byte[] parsePattern(String query) {
        String[] parts = query.trim().split("\\s+");
        if (parts.length == 0) return null;
        byte[] result = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.equals("??") || part.equals("?")) {
                result[i] = 0;
                continue;
            }
            if (part.length() != 2) return null;
            try {
                result[i] = (byte) Integer.parseInt(part, 16);
            } catch (NumberFormatException error) {
                return null;
            }
        }
        return result;
    }

    private byte[] parseMask(String query) {
        String[] parts = query.trim().split("\\s+");
        byte[] mask = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            mask[i] = (byte) (parts[i].contains("?") ? 0 : 0xff);
        }
        return mask;
    }

    // ------------------------------------------------------------------ xrefs

    private void findXrefs() {
        if (library == null) return;
        long target = cursorAddress;
        if (target < 0) {
            appendOutput(getString(R.string.edit_nothing));
            return;
        }
        xrefTarget = target;
        xrefs = new ArrayList<>();
        selectTab(TAB_XREFS);
        setBusy(true);
        appendOutput(getString(R.string.finding_xrefs));
        new Thread(() -> {
            List<Long> found = new ArrayList<>();
            String hex = Long.toHexString(target);
            long scanned = 0;
            for (Function function : library.functions()) {
                if (scanned > 2_000_000L) break;
                List<Instruction> instructions = library.disassembler()
                        .decode(function.start, 40_000, function.thumb);
                for (Instruction instruction : instructions) {
                    if (instruction.address >= function.end) break;
                    scanned++;
                    if (instruction.branchTarget == target) {
                        found.add(instruction.address);
                    } else if ((instruction.mnemonic.startsWith("adr")
                            || instruction.mnemonic.startsWith("ldr"))
                            && instruction.operands.toLowerCase(Locale.US).contains(hex)) {
                        found.add(instruction.address);
                    }
                    if (found.size() >= MAX_SEARCH_ROWS) break;
                }
                if (found.size() >= MAX_SEARCH_ROWS) break;
            }
            List<Long> result = found;
            runOnUiThread(() -> {
                xrefs = result;
                setBusy(false);
                rebuild();
                appendOutput(result.isEmpty() ? getString(R.string.xref_none)
                        : getString(R.string.xref_title, nameOf(target)) + " — "
                        + result.size());
            });
        }).start();
    }

    // ---------------------------------------------------------------- editing

    private void showEditDialog() {
        Function function = currentFunction();
        if (function == null && cursorAddress < 0) {
            appendOutput(getString(R.string.edit_nothing));
            return;
        }
        long address = cursorAddress;
        boolean booked = bookmarks.contains(function != null ? function.start : address);
        boolean patched = library.hasPatch(address);
        List<String> labels = new ArrayList<>();
        labels.add(getString(R.string.ctx_rename, nameOf(function != null
                ? function.start : address)));
        labels.add(getString(R.string.ctx_comment));
        labels.add(booked ? getString(R.string.ctx_bookmark_remove)
                : getString(R.string.ctx_bookmark_add));
        labels.add(getString(R.string.ctx_patch));
        if (patched) labels.add(getString(R.string.ctx_revert));
        labels.add(getString(R.string.ctx_xrefs));
        labels.add(getString(R.string.ctx_hex_window));
        labels.add(getString(R.string.ctx_copy_address));
        labels.add(getString(R.string.ctx_copy_line));
        labels.add(getString(R.string.ctx_copy_signature));
        labels.add(getString(R.string.ctx_copy_offset));
        String[] items = labels.toArray(new String[0]);
        final int base = patched ? 5 : 4;
        new AlertDialog.Builder(this)
                .setTitle(Ui.address(address))
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        renameCurrent();
                    } else if (which == 1) {
                        commentCurrent();
                    } else if (which == 2) {
                        toggleBookmark();
                    } else if (which == 3) {
                        showPatchDialog(address);
                    } else if (which == 4 && patched) {
                        revertPatch(address);
                    } else if (which == base) {
                        findXrefs();
                    } else if (which == base + 1) {
                        showHexWindow(address);
                    } else if (which == base + 2) {
                        copy(Ui.address(address));
                    } else if (which == base + 3) {
                        copyLine();
                    } else if (which == base + 4) {
                        copySignature();
                    } else if (which == base + 5) {
                        copyFileOffset();
                    }
                })
                .show();
    }

    private void copySignature() {
        Function function = currentFunction();
        if (function == null && cursorAddress >= 0) {
            function = library.functionStartingAt(cursorAddress);
        }
        if (function == null) {
            appendOutput(getString(R.string.no_function));
            return;
        }
        String pattern = Signature.of(library, function, 64);
        if (pattern.isEmpty()) {
            appendOutput(getString(R.string.not_found));
            return;
        }
        copy(pattern);
    }

    private void copyFileOffset() {
        long address = cursorAddress;
        if (address < 0) {
            Function function = currentFunction();
            if (function != null) address = function.start;
        }
        if (address < 0) {
            appendOutput(getString(R.string.no_function));
            return;
        }
        long offset = library.elf().virtualToFile(address);
        if (offset < 0) {
            appendOutput(getString(R.string.not_found));
            return;
        }
        copy(String.format(Locale.US, "0x%X", offset));
    }

    private void showHookDialog(long address) {
        Metadata metadata = library == null ? null : library.metadata();
        if (metadata == null) {
            appendOutput(getString(R.string.no_il2cpp));
            return;
        }
        Metadata.Type owner = null;
        Metadata.Method method = null;
        search:
        for (Metadata.Type type : metadata.types()) {
            for (Metadata.Method candidate : type.methods()) {
                if (candidate.address == address) {
                    owner = type;
                    method = candidate;
                    break search;
                }
            }
        }
        if (method == null || owner == null) {
            appendOutput(getString(R.string.hook_none));
            return;
        }

        String code = HookSource.build(library, owner, method);
        TextView body = new TextView(this);
        body.setText(code);
        body.setTextSize(11f);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setTextColor(getColor(R.color.ab_text));
        body.setTextIsSelectable(true);
        int pad = Math.round(14 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad, pad, pad);
        ScrollView scroller = new ScrollView(this);
        scroller.addView(body);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int height = Math.round(300 * getResources().getDisplayMetrics().density);
        content.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height));

        String head = owner.name() + "::" + method.name;
        final String signature = method.signature;
        final long target = method.address;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.hook_title, head))
                .setView(content)
                .create();
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        LinearLayout firstRow = new LinearLayout(this);
        firstRow.setOrientation(LinearLayout.HORIZONTAL);
        firstRow.setGravity(Gravity.CENTER);
        firstRow.addView(button(getString(R.string.hook_copy), () -> copy(code)));
        firstRow.addView(button(getString(R.string.hook_signature), () -> copy(signature)));
        LinearLayout secondRow = new LinearLayout(this);
        secondRow.setOrientation(LinearLayout.HORIZONTAL);
        secondRow.setGravity(Gravity.CENTER);
        secondRow.addView(button(getString(R.string.hook_show), () -> {
            dialog.dismiss();
            if (target > 0) navigateTo(target, true);
        }));
        secondRow.addView(button(getString(R.string.dlg_close), dialog::dismiss));
        actions.addView(firstRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
        actions.addView(secondRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
        content.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(72)));
        dialog.show();
    }

    private void showHexWindow(long address) {
        if (library == null || address < 0) return;
        long file = library.elf().virtualToFile(address);
        if (file < 0 || file >= library.originalBytes().length) {
            appendOutput(getString(R.string.not_found));
            return;
        }
        byte[] data = library.originalBytes();
        int available = (int) Math.min(512, data.length - file);
        available -= available % 8;
        if (available <= 0) {
            appendOutput(getString(R.string.not_found));
            return;
        }

        int[] shown = {(int) Math.min(128, available)};
        StringBuilder hexOut = new StringBuilder();
        TextView body = new TextView(this);
        body.setTextSize(10f);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        int pad = Math.round(14 * getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad, pad, pad);
        ScrollView scroller = new ScrollView(this);
        scroller.addView(body);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int height = Math.round(300 * getResources().getDisplayMetrics().density);
        content.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height));

        Runnable render = () -> {
            byte[] bytes = library.originalBytes();
            int length = Math.min(shown[0], bytes.length - (int) file);
            length -= length % 8;
            if (length <= 0) length = 8;
            SpannableStringBuilder text = new SpannableStringBuilder();
            Ui.append(text, getString(R.string.hex_title, Ui.address(address)) + "\n",
                    Ui.color(this, R.color.ab_name));
            Ui.append(text, "file 0x" + Long.toHexString(file).toUpperCase(Locale.US)
                            + "  " + length + " bytes\n\n",
                    Ui.color(this, R.color.ab_dim));
            hexOut.setLength(0);
            for (int row = 0; row * 8 < length; row++) {
                long rowAddress = address + row * 8L;
                Ui.append(text, Ui.address(rowAddress) + "  ",
                        Ui.color(this, R.color.ab_address));
                for (int i = 0; i < 8 && row * 8 + i < length; i++) {
                    int value = bytes[(int) file + row * 8 + i] & 0xff;
                    boolean changed = byteChanged(address + row * 8 + i, value);
                    Ui.append(text, String.format(Locale.US, "%02X ", value),
                            Ui.color(this, changed ? R.color.ab_number : R.color.ab_text));
                    if (hexOut.length() > 0) hexOut.append(' ');
                    hexOut.append(String.format(Locale.US, "%02X", value));
                }
                Ui.append(text, " ", Ui.color(this, R.color.ab_dim));
                for (int i = 0; i < 8 && row * 8 + i < length; i++) {
                    int value = bytes[(int) file + row * 8 + i] & 0xff;
                    char character = value >= 0x20 && value <= 0x7e ? (char) value : '.';
                    Ui.append(text, String.valueOf(character),
                            Ui.color(this, R.color.ab_string));
                }
                text.append('\n');
            }
            body.setText(text);
        };
        render.run();

        HorizontalScrollView sizeScroll = new HorizontalScrollView(this);
        LinearLayout sizes = new LinearLayout(this);
        sizes.setOrientation(LinearLayout.HORIZONTAL);
        sizes.setGravity(Gravity.CENTER_VERTICAL);
        for (int size : new int[]{16, 32, 64, 128, 256, 512}) {
            if (size > available) continue;
            sizes.addView(button(String.valueOf(size), () -> {
                shown[0] = size;
                render.run();
            }));
        }
        sizeScroll.addView(sizes);
        content.addView(sizeScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        new AlertDialog.Builder(this)
                .setTitle(Ui.address(address))
                .setView(content)
                .setPositiveButton(R.string.hex_copy,
                        (dialog, which) -> copy(hexOut.toString()))
                .setNegativeButton(R.string.dlg_close, null)
                .show();
    }

    private boolean byteChanged(long address, int value) {
        for (Library.Patch patch : library.patches().values()) {
            long delta = address - patch.address;
            if (delta < 0 || delta >= patch.before.length) continue;
            if ((patch.before[(int) delta] & 0xff) != value) return true;
        }
        return false;
    }

    private void renameCurrent() {        Function function = currentFunction();
        if (function == null) {
            appendOutput(getString(R.string.no_function));
            return;
        }
        EditText input = dialogInput(getString(R.string.rename_title),
                library.nameOf(function));
        new AlertDialog.Builder(this)
                .setTitle(R.string.rename_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    library.rename(function.start, input.getText().toString());
                    saveNotes();
                    rebuild();
                    appendOutput("Renamed " + Ui.address(function.start));
                })
                .setNeutralButton(R.string.rename_reset, (dialog, which) -> {
                    library.rename(function.start, "");
                    saveNotes();
                    rebuild();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void commentCurrent() {
        long address = cursorAddress;
        if (address < 0) return;
        EditText input = dialogInput(getString(R.string.comment_title, Ui.address(address)),
                library.commentAt(address) == null ? "" : library.commentAt(address));
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.comment_title, Ui.address(address)))
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    library.setComment(address, input.getText().toString());
                    saveNotes();
                    rebuild();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void toggleBookmark() {
        Function function = currentFunction();
        long address = function != null ? function.start : cursorAddress;
        if (address < 0) return;
        if (!bookmarks.add(address)) bookmarks.remove(address);
        saveNotes();
        rebuild();
        appendOutput(bookmarks.contains(address) ? "Bookmark added." : "Bookmark removed.");
    }

    // ----------------------------------------------------------------- patches

    private static final int PATCH_NOP = 0;
    private static final int PATCH_INVERT = 1;
    private static final int PATCH_ALWAYS = 2;
    private static final int PATCH_BYTES = 3;
    private static final int PATCH_RETURN = 4;
    private static final int PATCH_TRUE = 5;
    private static final int PATCH_FALSE = 6;
    private static final int PATCH_INT = 7;
    private static final int PATCH_FLOAT = 8;

    private void showPatchDialog(long address) {
        if (library == null) return;
        Function function = functionAt(address);
        Instruction instruction = library.disassembler().at(address,
                function != null && function.thumb);
        List<String> labels = new ArrayList<>();
        List<Integer> kinds = new ArrayList<>();
        if (instruction != null) {
            labels.add(getString(R.string.patch_nop));
            kinds.add(PATCH_NOP);
            if (instruction.conditional) {
                labels.add(getString(R.string.patch_invert));
                kinds.add(PATCH_INVERT);
            }
            if (instruction.branch && !instruction.call && instruction.branchTarget >= 0) {
                labels.add(getString(R.string.patch_always));
                kinds.add(PATCH_ALWAYS);
            }
        }
        labels.add(getString(R.string.patch_bytes));
        kinds.add(PATCH_BYTES);
        if (function != null) {
            labels.add(getString(R.string.patch_return));
            kinds.add(PATCH_RETURN);
            labels.add(getString(R.string.patch_true));
            kinds.add(PATCH_TRUE);
            labels.add(getString(R.string.patch_false));
            kinds.add(PATCH_FALSE);
            labels.add(getString(R.string.patch_int));
            kinds.add(PATCH_INT);
            labels.add(getString(R.string.patch_float));
            kinds.add(PATCH_FLOAT);
        }
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.patch_title, Ui.address(address)))
                .setItems(labels.toArray(new String[0]), (dialog, which) ->
                        applyPatch(kinds.get(which), address, function, instruction))
                .show();
    }

    private void applyPatch(int kind, long address, Function function,
                            Instruction instruction) {
        if (!library.isArm64() && library.elf().machine
                != dev.droiddisasm.elf.ElfFile.EM_ARM) {
            appendOutput(getString(R.string.problem_patch_unsupported));
            return;
        }
        if (kind == PATCH_INT || kind == PATCH_FLOAT) {
            EditText input = dialogInput(kind == PATCH_INT ? "value" : "float", "0");
            new AlertDialog.Builder(this)
                    .setTitle(kind == PATCH_INT ? R.string.patch_int : R.string.patch_float)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                        String text = input.getText().toString().trim();
                        try {
                            if (kind == PATCH_INT) {
                                long value = Long.decode(text);
                                installFunctionPatch(function,
                                        encodeReturnInt(function, (int) value), kind);
                            } else {
                                float value = Float.parseFloat(text);
                                installFunctionPatch(function,
                                        encodeReturnFloat(function, value), kind);
                            }
                        } catch (Throwable error) {
                            appendOutput(getString(R.string.problem_patch_bad_value));
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        if (kind == PATCH_BYTES) {
            EditText input = dialogInput("bytes (hex)", "");
            new AlertDialog.Builder(this)
                    .setTitle(R.string.patch_bytes)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                        byte[] bytes = parsePatchBytes(input.getText().toString());
                        if (bytes == null) {
                            appendOutput(getString(R.string.problem_patch_bad_value));
                            return;
                        }
                        installPatch(address, bytes, getString(R.string.patch_bytes));
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }

        byte[] bytes;
        String label;
        if (kind == PATCH_NOP) {
            bytes = encodeNop(address, instruction);
            label = getString(R.string.patch_nop);
        } else if (kind == PATCH_INVERT) {
            bytes = encodeInvert(address, instruction);
            label = getString(R.string.patch_invert);
        } else if (kind == PATCH_ALWAYS) {
            bytes = encodeAlways(address, instruction);
            label = getString(R.string.patch_always);
        } else if (kind == PATCH_RETURN) {
            installFunctionPatch(function, encodeReturn(function), kind);
            return;
        } else if (kind == PATCH_TRUE) {
            installFunctionPatch(function, encodeReturnValue(function, 1), kind);
            return;
        } else if (kind == PATCH_FALSE) {
            installFunctionPatch(function, encodeReturnValue(function, 0), kind);
            return;
        } else {
            return;
        }
        if (bytes == null) {
            appendOutput(getString(kind == PATCH_INVERT
                    ? R.string.problem_patch_not_branch : R.string.problem_patch_failed));
            return;
        }
        installPatch(address, bytes, label);
    }

    private void installFunctionPatch(Function function, byte[] bytes, int kind) {
        if (function == null) {
            appendOutput(getString(R.string.no_function));
            return;
        }
        if (bytes == null) {
            appendOutput(getString(R.string.problem_patch_failed));
            return;
        }
        if (function.size() < bytes.length) {
            appendOutput(getString(R.string.problem_patch_too_small));
            return;
        }
        String label = kind == PATCH_RETURN ? getString(R.string.patch_return)
                : kind == PATCH_TRUE ? getString(R.string.patch_true)
                : kind == PATCH_FALSE ? getString(R.string.patch_false)
                : kind == PATCH_INT ? getString(R.string.patch_int)
                : getString(R.string.patch_float);
        installPatch(function.start, bytes, label);
    }

    private void installPatch(long address, byte[] bytes, String label) {
        Library.Patch result = library.patch(address, bytes, label);
        if (result == null) {
            appendOutput(getString(R.string.problem_patch_failed));
            return;
        }
        appendOutput(getString(R.string.patch_done, Ui.address(address)));
        saveNotes();
        rebuild();
    }

    private void revertPatch(long address) {
        if (library.revertPatch(address)) {
            appendOutput(getString(R.string.patch_reverted));
            saveNotes();
            rebuild();
        } else {
            appendOutput(getString(R.string.problem_patch_failed));
        }
    }

    private byte[] parsePatchBytes(String text) {
        String clean = text.trim().replace("0x", "").replace("0X", "");
        if (clean.isEmpty()) return null;
        String[] parts = clean.split("[\\s,]+");
        byte[] bytes = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].length() != 2) return null;
            try {
                bytes[i] = (byte) Integer.parseInt(parts[i], 16);
            } catch (NumberFormatException error) {
                return null;
            }
        }
        return bytes;
    }

    private byte[] encodeNop(long address, Instruction instruction) {
        if (library.isArm64()) return le32(0xD503201F);
        boolean thumb = instruction != null && instruction.thumb;
        if (!thumb) return le32(0xE1A00000);
        if (instruction.size >= 4) return le16(0xBF00, 0xBF00);
        return le16(0xBF00);
    }

    private byte[] encodeInvert(long address, Instruction instruction) {
        if (instruction == null) return null;
        byte[] raw = library.elf().readVirtual(address, instruction.size);
        if (raw == null) return null;
        if (library.isArm64()) {
            if (raw.length < 4) return null;
            int word = readIntLE(raw, 0);
            if ((word & 0xFF000010) == 0x54000000) {
                word ^= 1;
            } else if ((word & 0x7E000000) == 0x34000000
                    || (word & 0x7E000000) == 0x36000000) {
                word ^= 0x01000000;
            } else {
                return null;
            }
            return le32(word);
        }
        if (instruction.thumb) {
            if (raw.length < 2) return null;
            int half = (raw[0] & 0xff) | ((raw[1] & 0xff) << 8);
            if ((half & 0xF000) != 0xD000) return null;
            int condition = (half >> 8) & 0xF;
            if (condition >= 0xE) return null;
            half = (half & 0xF0FF) | ((condition ^ 1) << 8);
            return le16(half);
        }
        if (raw.length < 4) return null;
        int word = readIntLE(raw, 0);
        if ((word & 0x0E000000) != 0x0A000000 || (word & 0x01000000) != 0) return null;
        int condition = (word >>> 28) & 0xF;
        if (condition >= 0xE) return null;
        word = (word & 0x0FFFFFFF) | ((condition ^ 1) << 28);
        return le32(word);
    }

    private byte[] encodeAlways(long address, Instruction instruction) {
        if (instruction == null || instruction.branchTarget < 0) return null;
        long target = instruction.branchTarget;
        if (library.isArm64()) {
            long delta = target - address;
            if ((delta & 3) != 0) return null;
            int imm26 = (int) (delta >> 2);
            return le32(0x14000000 | (imm26 & 0x03FFFFFF));
        }
        if (instruction.thumb) {
            if (instruction.size != 2) return null;
            long delta = target - (address + 4);
            if ((delta & 1) != 0 || delta < -2048 || delta > 2046) return null;
            int imm11 = (int) (delta >> 1);
            return le16(0xE000 | (imm11 & 0x7FF));
        }
        long delta = target - (address + 8);
        if ((delta & 3) != 0) return null;
        int imm24 = (int) (delta >> 2);
        if (imm24 < -0x800000 || imm24 > 0x7FFFFF) return null;
        return le32(0xEA000000 | (imm24 & 0xFFFFFF));
    }

    private byte[] encodeReturn(Function function) {
        if (library.isArm64()) return le32(0xD65F03C0);
        if (function != null && function.thumb) return le16(0x4770);
        return le32(0xE12FFF1E);
    }

    private byte[] encodeReturnValue(Function function, int value) {
        if (library.isArm64()) {
            return le32(0x52800000 | ((value & 1) << 5), 0xD65F03C0);
        }
        if (function != null && function.thumb) {
            return le16(0x2000 | (value & 1), 0x4770);
        }
        return le32(0xE3A00000 | (value & 1), 0xE12FFF1E);
    }

    private byte[] encodeReturnInt(Function function, int value) {
        if (library.isArm64()) {
            int low = value & 0xFFFF;
            int high = (value >>> 16) & 0xFFFF;
            if (high == 0) {
                return le32(0x52800000 | (low << 5), 0xD65F03C0);
            }
            return le32(0x52800000 | (low << 5),
                    0x72A00000 | (high << 5), 0xD65F03C0);
        }
        if (function != null && function.thumb) {
            if ((value & ~0xFF) == 0) {
                return le16(0x2000 | (value & 0xFF), 0x4770);
            }
            int low = value & 0xFFFF;
            int high = (value >>> 16) & 0xFFFF;
            int first = 0xF240 | (((low >> 11) & 1) << 10) | ((low >> 12) & 0xF);
            int second = (((low >> 8) & 7) << 12) | (low & 0xFF);
            if (high == 0) return le16(first, second, 0x4770);
            int first2 = 0xF2C0 | (((high >> 11) & 1) << 10) | ((high >> 12) & 0xF);
            int second2 = (((high >> 8) & 7) << 12) | (high & 0xFF);
            return le16(first, second, first2, second2, 0x4770);
        }
        int low = value & 0xFFFF;
        int high = (value >>> 16) & 0xFFFF;
        int movw = 0xE3000000 | ((low & 0xF000) << 12) | (low & 0xFFF);
        if (high == 0) return le32(movw, 0xE12FFF1E);
        int movt = 0xE3400000 | ((high & 0xF000) << 12) | (high & 0xFFF);
        return le32(movw, movt, 0xE12FFF1E);
    }

    private byte[] encodeReturnFloat(Function function, float value) {
        int bits = Float.floatToIntBits(value);
        if (library.isArm64()) {
            return le32(0x1C000040, 0xD65F03C0, bits);
        }
        if (function != null && function.thumb) {
            int[] halves = new int[5];
            halves[0] = 0x4801;
            halves[1] = 0x4770;
            halves[2] = 0xBF00;
            int valueOffset = 6;
            if ((function.start & 3) == 0) {
                valueOffset = 8;
                halves[3] = 0xBF00;
            }
            byte[] out = new byte[valueOffset + 4];
            for (int i = 0; i < valueOffset / 2; i++) {
                out[i * 2] = (byte) (halves[i] & 0xff);
                out[i * 2 + 1] = (byte) (halves[i] >> 8);
            }
            for (int i = 0; i < 4; i++) {
                out[valueOffset + i] = (byte) (bits >>> (i * 8));
            }
            return out;
        }
        return le32(0xE59F0000, 0xE12FFF1E, bits);
    }

    private static byte[] le32(int... words) {
        byte[] out = new byte[words.length * 4];
        for (int i = 0; i < words.length; i++) {
            out[i * 4] = (byte) words[i];
            out[i * 4 + 1] = (byte) (words[i] >>> 8);
            out[i * 4 + 2] = (byte) (words[i] >>> 16);
            out[i * 4 + 3] = (byte) (words[i] >>> 24);
        }
        return out;
    }

    private static byte[] le16(int... halves) {
        byte[] out = new byte[halves.length * 2];
        for (int i = 0; i < halves.length; i++) {
            out[i * 2] = (byte) halves[i];
            out[i * 2 + 1] = (byte) (halves[i] >>> 8);
        }
        return out;
    }

    private static int readIntLE(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff) | ((bytes[offset + 1] & 0xff) << 8)
                | ((bytes[offset + 2] & 0xff) << 16)
                | ((bytes[offset + 3] & 0xff) << 24);
    }

    private static String bytesText(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 3);
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) text.append(' ');
            text.append(String.format(Locale.US, "%02X", bytes[i] & 0xff));
        }
        return text.toString();
    }

    private EditText dialogInput(String hint, String value) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setText(value);
        input.setSingleLine(true);
        input.setTextSize(14f);
        input.setTypeface(android.graphics.Typeface.MONOSPACE);
        input.setTextColor(Ui.color(this, R.color.ab_text));
        input.setBackgroundResource(R.drawable.bg_input);
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        return input;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void copy(String text) {        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("droiddisasm", text));
        Toast.makeText(this, getString(R.string.copied, text), Toast.LENGTH_SHORT).show();
    }

    private void copyLine() {
        Row row = selectedRow >= 0 && selectedRow < rows.size() ? rows.get(selectedRow) : null;
        if (row == null) return;
        copy(row.text.toString());
    }

    // ------------------------------------------------------------------ export

    private void showExportDialog() {
        if (library == null) {
            appendOutput(getString(R.string.reopen_to_export));
            return;
        }
        List<String> labels = new ArrayList<>();
        List<String> kinds = new ArrayList<>();
        labels.add(getString(R.string.export_lst));
        kinds.add("lst");
        labels.add(getString(R.string.export_c_one));
        kinds.add("c_one");
        labels.add(getString(R.string.export_c));
        kinds.add("c_all");
        if (library.metadata() != null) {
            labels.add(getString(R.string.export_dump));
            kinds.add("dump");
        }
        if (!library.patches().isEmpty()) {
            labels.add(getString(R.string.export_so));
            kinds.add("so");
            labels.add(getString(R.string.export_gg));
            kinds.add("gg");
        }
        if (archiveEntry != null) {
            labels.add(getString(R.string.export_apk));
            kinds.add("apk");
        }
        if (diffOld != null) {
            labels.add(getString(R.string.export_diff));
            kinds.add("diff");
        }
        labels.add("Save .txt (Info)");
        kinds.add("info");
        String[] items = labels.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(R.string.menu_export)
                .setItems(items, (dialog, which) -> {
                    String kind = kinds.get(which);
                    if (kind.equals("dump")) {
                        showDumpDialog();
                    } else if (kind.equals("gg")) {
                        showScriptDialog(GgScript.build(library));
                    } else {
                        startExport(kind);
                    }
                })
                .show();
    }

    private void startExport(String kind) {
        if (library == null) return;
        exportKind = kind;
        String name;
        if (kind.equals("apk")) {
            name = dev.droiddisasm.pkg.ApkBuilder.outputName(archiveName);
            createDocument.launch(name);
            return;
        }
        name = library.displayName().replaceAll(
                "[^A-Za-z0-9._-]", "_");
        String extension = kind.equals("lst") ? ".lst"
                : kind.equals("cs") ? ".cs"
                : kind.equals("cs_rt") ? ".c"
                : kind.equals("gg") ? ".lua"
                : kind.equals("so") ? ".so"
                : kind.equals("c_one") || kind.equals("c_all") ? ".c"
                : ".txt";
        if (!name.toLowerCase(Locale.US).endsWith(extension)) {
            name = name + extension;
        }
        createDocument.launch(name);
    }

    private void showDumpDialog() {
        Metadata metadata = library == null ? null : library.metadata();
        if (metadata == null) {
            appendOutput(getString(R.string.no_il2cpp));
            return;
        }
        List<String> images = new ArrayList<>();
        images.add(getString(R.string.il2cpp_all));
        images.addAll(metadata.imageNames());

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, dp(8), pad, 0);

        TextView stats = new TextView(this);
        stats.setTypeface(android.graphics.Typeface.MONOSPACE);
        stats.setTextSize(12f);
        stats.setTextColor(Ui.color(this, R.color.ab_dim));
        stats.setText(getString(R.string.dump_stats, metadata.typeCount(),
                metadata.imageCount(), metadata.methodCount()));
        box.addView(stats);

        Spinner spinner = new Spinner(this, Spinner.MODE_DROPDOWN);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, images);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        int initial = il2cppImage + 1;
        if (initial < 0 || initial >= images.size()) initial = 0;
        spinner.setSelection(initial);
        box.addView(spinner);

        TextView maxLabel = new TextView(this);
        maxLabel.setText(R.string.dump_max);
        maxLabel.setTextColor(Ui.color(this, R.color.ab_dim));
        maxLabel.setTextSize(12f);
        box.addView(maxLabel);

        EditText maxInput = new EditText(this);
        maxInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        maxInput.setText(String.valueOf(dumpMax));
        box.addView(maxInput);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.dump_title)
                .setView(box)
                .setPositiveButton(R.string.dump_export_cs, null)
                .setNeutralButton(R.string.dump_export_c, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                prepareDump(spinner, maxInput);
                startExport("cs");
                dialog.dismiss();
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                prepareDump(spinner, maxInput);
                startExport("cs_rt");
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    private void prepareDump(Spinner spinner, EditText maxInput) {
        Metadata metadata = library == null ? null : library.metadata();
        if (metadata == null) return;
        int position = spinner.getSelectedItemPosition();
        exportImage = position <= 0 ? null : metadata.imageName(position - 1);
        int max;
        try {
            max = Integer.parseInt(maxInput.getText().toString().trim());
        } catch (NumberFormatException error) {
            max = 0;
        }
        if (max < 0) max = 0;
        exportMax = max;
        dumpMax = max;
    }

    private void showScriptDialog(String script) {
        TextView body = new TextView(this);
        body.setText(script);
        body.setTextSize(10f);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setTextColor(Ui.color(this, R.color.ab_text));
        body.setTextIsSelectable(true);
        int pad = dp(14);
        body.setPadding(pad, pad, pad, pad);
        ScrollView scroller = new ScrollView(this);
        scroller.addView(body);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.gg_preview_title)
                .setView(content)
                .create();
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        actions.addView(button(getString(R.string.hook_copy), () -> copy(script)));
        actions.addView(button(getString(R.string.gg_save), () -> {
            dialog.dismiss();
            startExport("gg");
        }));
        actions.addView(button(getString(R.string.dlg_close), dialog::dismiss));
        content.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));
        dialog.show();
    }

    private void onExportTarget(Uri uri) {
        if (uri == null || library == null || exportKind == null) return;
        String kind = exportKind;
        exportKind = null;
        setBusy(true);
        new Thread(() -> {
            try (OutputStream output = getContentResolver().openOutputStream(uri,
                    "apk".equals(kind) ? "w" : "wt")) {
                if (output == null) throw new Exception("no stream");
                if (kind.equals("apk")) {
                    byte[] source = archiveSource;
                    if (source == null) {
                        if (archiveSourcePath == null) {
                            throw new Exception(getString(R.string.apk_source_missing));
                        }
                        try (InputStream input = new FileInputStream(archiveSourcePath)) {
                            source = readStream(input);
                        }
                    }
                    String entry = archiveEntry;
                    if (entry == null) {
                        throw new Exception(getString(R.string.apk_no_entry));
                    }
                    byte[] content = library.originalBytes();
                    long size = dev.droiddisasm.pkg.ApkBuilder.rebuild(
                            source, entry, content, getCacheDir(), output);
                    String saved = uri.toString();
                    runOnUiThread(() -> {
                        setBusy(false);
                        appendOutput(getString(R.string.saved, saved));
                        appendOutput(getString(R.string.apk_built, size / 1024));
                        promptInstallApk(uri);
                    });
                    return;
                }
                if (kind.equals("so")) {
                    output.write(library.originalBytes());
                    String saved = uri.toString();
                    runOnUiThread(() -> {
                        setBusy(false);
                        appendOutput(getString(R.string.saved, saved));
                    });
                    return;
                }
                StringBuilder text = new StringBuilder();
                if (kind.equals("info")) {
                    buildInfoRowsInto(text);
                } else if (kind.equals("diff")) {
                    text.append(buildDiffText());
                } else if (kind.equals("cs")) {
                    text.append(ApiDump.build(library, exportImage, exportMax));
                } else if (kind.equals("cs_rt")) {
                    text.append(ApiDump.buildRuntime(library, exportImage, exportMax));
                } else if (kind.equals("gg")) {
                    text.append(GgScript.build(library));
                } else if (kind.equals("c_one")) {
                    Function function = currentFunction();
                    if (function == null) throw new Exception(getString(R.string.no_function));
                    text.append(Pseudocode.generate(library, function));
                } else if (kind.equals("c_all")) {
                    for (Function function : library.functions()) {
                        if (!library.isArm64()) break;
                        text.append(Pseudocode.generate(library, function)).append("\n");
                        if (text.length() > 8_000_000) break;
                    }
                } else {
                    for (Function function : library.functions()) {
                        text.append("\n; ").append(library.nameOf(function)).append('\n');
                        List<Instruction> instructions = library.disassembler()
                                .decode(function.start, 40_000, function.thumb);
                        for (Instruction instruction : instructions) {
                            if (instruction.address >= function.end) break;
                            text.append(Ui.address(instruction.address)).append("  ")
                                    .append(Ui.pad(instruction.mnemonic, 7)).append(' ')
                                    .append(instruction.operands).append('\n');
                        }
                        if (text.length() > 32_000_000) break;
                    }
                }
                output.write(text.toString().getBytes(StandardCharsets.UTF_8));
                String saved = uri.toString();
                runOnUiThread(() -> {
                    setBusy(false);
                    appendOutput(getString(R.string.saved, saved));
                });
            } catch (Throwable error) {
                runOnUiThread(() -> {
                    setBusy(false);
                    appendOutput(getString(R.string.cannot_write) + " " + error.getMessage());
                });
            }
        }).start();
    }

    private void promptInstallApk(Uri apkUri) {
        if (!dev.droiddisasm.update.Installer.canInstall(this)) {
            pendingExportApk = apkUri;
            appendOutput(getString(R.string.apk_permission));
            dev.droiddisasm.update.Installer.requestPermission(this);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.apk_install_title)
                .setMessage(R.string.apk_install_message)
                .setPositiveButton(R.string.apk_install, (dialog, which) -> {
                    if (!dev.droiddisasm.update.Installer.open(this, apkUri)) {
                        appendOutput(getString(R.string.apk_install_failed));
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void buildCsInto(StringBuilder text) {
        Metadata metadata = library.metadata();
        if (metadata == null) return;
        text.append("// IL2CPP dump v").append(metadata.version)
                .append(", ").append(metadata.typeCount()).append(" types\n\n");
        for (Metadata.Type type : metadata.types()) {
            if (text.length() > 12_000_000) break;
            text.append("// ").append(type.fullName()).append('\n')
                    .append(type.declaration()).append(" {\n");
            for (Metadata.Field field : type.fields()) {
                text.append("    ").append(field.typeName).append(' ')
                        .append(field.name).append(";\n");
            }
            for (Metadata.Method method : type.methods()) {
                text.append("    ").append(method.signature).append("  ")
                        .append(getString(R.string.no_code)).append('\n');
            }
            text.append("}\n\n");
        }
    }

    private void buildInfoRowsInto(StringBuilder text) {
        text.append("File       : ").append(library.displayName()).append('\n')
                .append("Size       : ").append(library.originalBytes().length).append('\n')
                .append("Format     : ELF").append(library.elf().is64 ? "64" : "32")
                .append(", ").append(library.elf().typeName()).append('\n')
                .append("Processor  : ").append(library.architecture()).append('\n')
                .append("Entry      : ").append(Ui.address(library.entryAddress())).append('\n')
                .append("Segments   : ").append(library.elf().segments().size()).append('\n')
                .append("Functions  : ").append(library.functions().size()).append('\n')
                .append("Imports    : ").append(library.imports().size()).append('\n')
                .append("Strings    : ").append(library.strings().size()).append('\n')
                .append("IL2CPP     : ").append(library.metadata() == null
                        ? getString(R.string.info_none)
                        : "v" + library.metadata().version + ", "
                        + library.metadata().typeCount() + " types").append('\n');
    }

    // ------------------------------------------------------------------- help

    private void showHelp() {
        String[] pages = {
                getString(R.string.tutorial_title_1) + "\n\n"
                        + getString(R.string.tutorial_text_1),
                getString(R.string.tutorial_title_2) + "\n\n"
                        + getString(R.string.tutorial_text_2),
                getString(R.string.tutorial_title_3) + "\n\n"
                        + getString(R.string.tutorial_text_3),
                getString(R.string.tutorial_title_4) + "\n\n"
                        + getString(R.string.tutorial_text_4)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.menu_help)
                .setMessage(pages[0] + "\n\n" + pages[1] + "\n\n" + pages[2]
                        + "\n\n" + pages[3])
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    // ---------------------------------------------------------------- helpers

    private Function currentFunction() {
        if (library == null) return null;
        Function function = library.functionAt(cursorAddress);
        if (function != null) return function;
        function = library.functionStartingAt(anchor);
        if (function != null) return function;
        if (!library.functions().isEmpty()) return library.functions().get(0);
        return null;
    }

    private Function functionAt(long address) {
        if (library == null || address < 0) return null;
        return library.functionAt(address);
    }

    private String nameOf(long address) {
        if (library == null || address < 0) return "-";
        Function function = library.functionStartingAt(address);
        if (function != null) return library.nameOf(function);
        function = library.functionAt(address);
        if (function != null) return library.nameOf(function);
        ElfSection section = library.elf().sectionContaining(address);
        return section == null ? "-" : section.name;
    }

    private void navigateTo(long address, boolean push) {
        if (library == null || address < 0) return;
        long previous = cursorAddress;
        long virtual = address;
        if (!library.isExecutableAddress(address)) {
            long mapped = library.elf().fileToVirtual(address);
            if (mapped >= 0) virtual = mapped;
        }
        if (push && previous >= 0) backStack.push(previous);
        if (backStack.size() > 64) backStack.removeLast();
        cursorAddress = virtual;
        anchor = virtual;
        band.setCursor(virtual);
        updateStatus();
        if (library.isExecutableAddress(virtual)) {
            filter.setText("");
            filterText = "";
            if (tab == TAB_VIEW) {
                rebuild();
            } else {
                selectTab(TAB_VIEW);
            }
            scrollToAddress(virtual);
        } else {
            if (tab == TAB_HEX) {
                rebuild();
            } else {
                selectTab(TAB_HEX);
            }
            long offset = library.elf().virtualToFile(virtual);
            if (offset >= 0) {
                int position = (int) (offset / 8);
                selectedRow = position;
                adapter.setSelected(position);
                list.setSelection(position);
            }
        }
    }

    private void updateStatus() {
        if (library == null) {
            status.setText(R.string.home_empty);
            fileTitle.setText(R.string.app_name);
            return;
        }
        fileTitle.setText(library.displayName());
        if (cursorAddress < 0) {
            status.setText("no selection     [" + library.displayName() + "]");
            return;
        }
        status.setText(String.format(Locale.US, "%08X: %s    [%s]",
                cursorAddress, nameOf(cursorAddress), library.displayName()));
    }

    private void appendOutput(String line) {
        String stamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String current = output.getText().toString();
        StringBuilder text = new StringBuilder(current);
        if (text.length() > 0) text.append('\n');
        text.append(stamp).append("  ").append(line);
        String[] lines = text.toString().split("\n");
        if (lines.length > 300) {
            StringBuilder trimmed = new StringBuilder();
            for (int i = lines.length - 300; i < lines.length; i++) {
                if (trimmed.length() > 0) trimmed.append('\n');
                trimmed.append(lines[i]);
            }
            output.setText(trimmed.toString());
        } else {
            output.setText(text.toString());
        }
        outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void toggleOutput() {
        ViewGroup.LayoutParams params = outputScroll.getLayoutParams();
        boolean expanded = params.height != dp(56);
        params.height = expanded ? dp(56) : dp(168);
        outputScroll.setLayoutParams(params);
        outputTitle.setText(expanded
                ? R.string.output_window : R.string.output_collapse);
    }

    private static final class Row {
        final CharSequence text;
        final long address;
        long fileOffset = -1;
        int typeIndex = -1;

        Row(CharSequence text, long address) {
            this.text = text;
            this.address = address;
        }
    }

    private final class ListSource implements LineAdapter.Source {
        private final List<Row> data;

        ListSource(List<Row> data) {
            this.data = data;
        }

        @Override
        public int count() {
            return data.size();
        }

        @Override
        public CharSequence line(int index) {
            return data.get(index).text;
        }

        @Override
        public long addressAt(int index) {
            return data.get(index).address;
        }
    }
}
