package com.onlyicing.dnsconsole;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.engine.AiClient;
import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.Catalog;
import com.onlyicing.dnsconsole.engine.ComparisonReport;
import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.CountryExpiry;
import com.onlyicing.dnsconsole.engine.CountryMonitor;
import com.onlyicing.dnsconsole.engine.CountryStore;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.Diagnostics;
import com.onlyicing.dnsconsole.engine.DnsProber;
import com.onlyicing.dnsconsole.engine.MtuDiagnostics;
import com.onlyicing.dnsconsole.engine.NetworkAdvisor;
import com.onlyicing.dnsconsole.engine.NetworkFacts;
import com.onlyicing.dnsconsole.engine.NetworkPath;
import com.onlyicing.dnsconsole.engine.NetworkScanner;
import com.onlyicing.dnsconsole.engine.PathRoute;
import com.onlyicing.dnsconsole.engine.RankProfile;
import com.onlyicing.dnsconsole.engine.RankWeights;
import com.onlyicing.dnsconsole.engine.EdgeResult;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.Ranking;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.ResultRow;
import com.onlyicing.dnsconsole.engine.RunSummary;
import com.onlyicing.dnsconsole.engine.TargetService;
import com.onlyicing.dnsconsole.engine.UnitResult;
import com.onlyicing.dnsconsole.engine.BufferbloatAnalyzer;
import com.onlyicing.dnsconsole.engine.BufferbloatConfig;
import com.onlyicing.dnsconsole.ui.Anim;
import com.onlyicing.dnsconsole.ui.BufferbloatDialog;
import com.onlyicing.dnsconsole.ui.CountryMonitorDialog;
import com.onlyicing.dnsconsole.ui.CountryService;
import com.onlyicing.dnsconsole.ui.DiscoveryDialog;
import com.onlyicing.dnsconsole.ui.DiscoveryStore;
import com.onlyicing.dnsconsole.ui.DnsManagerDialog;
import com.onlyicing.dnsconsole.ui.HistoryStore;
import com.onlyicing.dnsconsole.ui.ModelBrowserDialog;
import com.onlyicing.dnsconsole.ui.NetworkReportDialog;
import com.onlyicing.dnsconsole.ui.ResolverAdapter;
import com.onlyicing.dnsconsole.ui.ResolverStore;
import com.onlyicing.dnsconsole.ui.ResultsAdapter;
import com.onlyicing.dnsconsole.ui.RunController;
import com.onlyicing.dnsconsole.ui.SettingsDialog;
import com.onlyicing.dnsconsole.ui.SystemDns;
import com.onlyicing.dnsconsole.ui.TargetAdapter;
import com.onlyicing.dnsconsole.ui.ThemeApplier;
import com.onlyicing.dnsconsole.ui.UiSettings;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Native workspace UI. No WebView, no embedded HTTP server: the benchmark runs in this
 * process on a bounded thread pool and the UI is plain Android views.
 */
public final class MainActivity extends AppCompatActivity implements RunController.Ui {

    private static final String PREFS = "dns_console";
    private static final String PREF_AI_KEY = "ai_key";
    private static final String PREF_AI_MODEL = "ai_model";

    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private RunController controller;
    private ResolverAdapter resolverAdapter;
    private TargetAdapter targetAdapter;
    private ResultsAdapter resultsAdapter;
    private SharedPreferences prefs;
    private UiSettings ui;
    private ResolverStore resolverStore;
    private HistoryStore history;
    private DiscoveryStore discoveryStore;
    private DiscoveryDialog discoveryDialog;
    private CountryService countryService;
    private CountryMonitorDialog countryDialog;
    private RankProfile rankProfile = RankProfile.FASTEST;
    private RankWeights customWeights = RankProfile.defaultWeights(RankProfile.BALANCED);
    private final Set<String> countryFilter = new LinkedHashSet<>();
    private List<ResultsAdapter.Row> displayedRows = new ArrayList<>();
    private boolean paused;
    private BufferbloatDialog bloatDialog;
    private PathRoute bloatRoute;
    private BufferbloatAnalyzer.Result lastBufferbloat;
    private DnsManagerDialog dnsManager;
    private SettingsDialog settingsDialog;
    private NetworkReportDialog networkReport;
    private static final int REQ_IMPORT_LIST = 4711;
    private static final int REQ_IMPORT_FONT = 4712;

    private NetworkFacts lastFacts = NetworkFacts.unavailable("not scanned yet");
    private MtuDiagnostics.Result vpnMtu;
    private MtuDiagnostics.Result directMtu;
    private String vpnPathState = "";
    private String directPathState = "";

    private View statusDot;
    private TextView statusText;
    private TextView progressText;
    private TextView btnRun;
    private TextView btnStop;
    private TextView btnPause;
    private ProgressBar progressBar;

    private TextView metricBestValue;
    private TextView metricBestSub;
    private TextView metricDnsValue;
    private TextView metricDnsSub;
    private TextView metricEdgeValue;
    private TextView metricEdgeSub;
    private TextView metricLossValue;
    private TextView metricLossSub;

    private TextView resolverCount;
    private EditText resolverInput;
    private EditText targetCustomInput;
    private TextView targetCount;
    private LinearLayout resultTabs;
    private TextView resultCount;
    private TextView resultSort;
    private TextView resultEmpty;
    private TextView resultCountry;
    private TextView resultDetect;
    private TextView resultAi;
    private RecyclerView resultList;

    private TextView logMeta;
    private TextView logText;
    private ScrollView logScroll;

    private EditText aiKey;
    private EditText aiModel;
    private TextView aiStatus;
    private TextView aiRun;
    private TextView aiOutput;
    private TextView aiEmpty;

    private int samples = BenchmarkConfig.DEFAULT_SAMPLES;
    private int timeoutMs = BenchmarkConfig.DEFAULT_TIMEOUT_MS;
    private int workers = BenchmarkConfig.DEFAULT_WORKERS;
    private boolean tcp;
    private boolean running;

    private String activeTargetKey;
    private String sortMode = "dns";
    private RunSummary summary;
    /** Guards the coalesced live-result repaint: at most one pass is queued at a time. */
    private final java.util.concurrent.atomic.AtomicBoolean liveRefreshQueued =
            new java.util.concurrent.atomic.AtomicBoolean();

    private final LogBus.Sink logSink = new LogBus.Sink() {
        @Override
        public void onLine(final String line) {
            uiHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (line.isEmpty()) {
                        logText.setText("");
                        logMeta.setText("0 lines");
                        return;
                    }
                    String current = logText.getText().toString();
                    String next = current.isEmpty() ? line : current + "\n" + line;
                    if (next.length() > 24000) next = next.substring(next.length() - 24000);
                    logText.setText(next);
                    logMeta.setText(LogBus.size() + " lines");
                    logScroll.post(new Runnable() {
                        @Override
                        public void run() {
                            logScroll.fullScroll(View.FOCUS_DOWN);
                        }
                    });
                }
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Leave the branded starting theme as soon as the activity exists (see
        // Theme.Pinglens.Start); everything below paints the console workspace.
        setTheme(R.style.Theme_DnsConsole);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        ui = new UiSettings(this);
        resolverStore = new ResolverStore(this);
        history = new HistoryStore(this);
        discoveryStore = new DiscoveryStore(this);
        countryService = new CountryService(discoveryStore.countries());
        ThemeApplier.applyFull(this, ui);

        Object retained = getLastCustomNonConfigurationInstance();
        controller = retained instanceof RunController ? (RunController) retained
                : new RunController(getApplicationContext());
        controller.attach(this);

        bindViews();
        setupRail();
        setupResolvers();
        setupTargets();
        setupConfig();
        setupResults();
        setupLog();
        setupAi();
        setupTools();
        setupNetworkPath();
        updateConfigUi();
        if (resolverAdapter != null) resolverAdapter.setSettings(ui);
        if (targetAdapter != null) targetAdapter.setSettings(ui);
        if (resultsAdapter != null) resultsAdapter.setSettings(ui);
        applyCustomization();
        refreshNetworkState();

        TextView version = findViewById(R.id.rail_version);
        version.setText("v" + BuildConfig.VERSION_NAME);
        TextView infoVersion = findViewById(R.id.info_version);
        infoVersion.setText(getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME
                + "\n" + getString(R.string.app_tagline)
                + "\nNative Android build — no WebView, no Python runtime.\n"
                + "DNS engine measures one A query per sample; see the notes above.");

        LogBus.log("INFO", "workspace ready · " + BuildConfig.VERSION_NAME);
        restoreState();
    }

    private void bindViews() {
        statusDot = findViewById(R.id.status_dot);
        statusText = findViewById(R.id.status_text);
        progressText = findViewById(R.id.progress_text);
        btnRun = findViewById(R.id.btn_run);
        btnStop = findViewById(R.id.btn_stop);
        btnPause = findViewById(R.id.btn_pause);
        progressBar = findViewById(R.id.run_progress);

        metricBestValue = findViewById(R.id.metric_best_value);
        metricBestSub = findViewById(R.id.metric_best_sub);
        metricDnsValue = findViewById(R.id.metric_dns_value);
        metricDnsSub = findViewById(R.id.metric_dns_sub);
        metricEdgeValue = findViewById(R.id.metric_edge_value);
        metricEdgeSub = findViewById(R.id.metric_edge_sub);
        metricLossValue = findViewById(R.id.metric_loss_value);
        metricLossSub = findViewById(R.id.metric_loss_sub);

        resolverCount = findViewById(R.id.resolver_count);
        resolverInput = findViewById(R.id.resolver_input);
        targetCustomInput = findViewById(R.id.target_custom_input);
        targetCount = findViewById(R.id.target_count);
        resultTabs = findViewById(R.id.result_tabs);
        resultCount = findViewById(R.id.result_count);
        resultSort = findViewById(R.id.result_sort);
        resultCountry = findViewById(R.id.result_country);
        resultDetect = findViewById(R.id.result_detect);
        resultAi = findViewById(R.id.result_ai);
        resultEmpty = findViewById(R.id.result_empty);
        resultList = findViewById(R.id.result_list);

        logMeta = findViewById(R.id.log_meta);
        logText = findViewById(R.id.log_text);
        logScroll = findViewById(R.id.log_scroll);

        aiKey = findViewById(R.id.ai_key);
        aiModel = findViewById(R.id.ai_model);
        aiStatus = findViewById(R.id.ai_status);
        aiRun = findViewById(R.id.ai_run);
        aiOutput = findViewById(R.id.ai_output);
        aiEmpty = findViewById(R.id.ai_empty);
    }

    private void setupRail() {
        final View navTest = findViewById(R.id.nav_test);
        final View navAi = findViewById(R.id.nav_ai);
        final View navInfo = findViewById(R.id.nav_info);
        navTest.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showWorkspace(0);
            }
        });
        navAi.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showWorkspace(1);
            }
        });
        navInfo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showWorkspace(2);
            }
        });
        showWorkspace(0);
    }

    private void showWorkspace(int index) {
        View test = findViewById(R.id.workspace_test);
        View ai = findViewById(R.id.workspace_ai);
        View info = findViewById(R.id.workspace_info);
        test.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        ai.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        info.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        styleNav(R.id.nav_test, index == 0);
        styleNav(R.id.nav_ai, index == 1);
        styleNav(R.id.nav_info, index == 2);
    }

    private void styleNav(int id, boolean selected) {
        TextView view = findViewById(id);
        UiSettings.Palette palette = ui.palette();
        view.setTextColor(selected ? palette.text : palette.textDim);
        if (selected) {
            view.setBackgroundResource(R.drawable.bg_rail_item_on);
        } else {
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        }
    }

    private void setupResolvers() {
        List<ResolverAdapter.Item> items = new ArrayList<>();
        resolverAdapter = new ResolverAdapter(items, new ResolverAdapter.OnChange() {
            @Override
            public void onChange() {
                updateResolverCount();
            }
        });
        RecyclerView list = findViewById(R.id.resolver_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(resolverAdapter);

        findViewById(R.id.resolver_add).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addCustomResolver();
            }
        });
        resolverInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    addCustomResolver();
                    return true;
                }
                return false;
            }
        });
        View discover = findViewById(R.id.resolver_discover);
        if (discover != null) {
            discover.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openDiscovery();
                }
            });
        }
        findViewById(R.id.resolver_all).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resolverAdapter.selectAll(true);
            }
        });
        findViewById(R.id.resolver_none).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resolverAdapter.selectAll(false);
            }
        });
        findViewById(R.id.resolver_manage).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDnsManager();
            }
        });
        rebuildResolverItems();
        updateResolverCount();
    }

    /** Rebuilds the visible resolver list from the persisted store (hidden / custom / selection). */
    private void rebuildResolverItems() {
        List<ResolverAdapter.Item> items = new ArrayList<>();
        Set<String> hidden = resolverStore.hidden();
        Set<String> stored = resolverStore.selection();
        if (stored == null) stored = new HashSet<>();
        boolean useStored = !stored.isEmpty();

        int index = 0;
        for (Resolver resolver : Catalog.resolvers()) {
            if (hidden.contains(ResolverStore.normalize(resolver.address))) continue;
            boolean selected = useStored
                    ? stored.contains(ResolverStore.normalize(resolver.address))
                    : (index == 0 || index == 2 || index == 4);
            items.add(new ResolverAdapter.Item(discoveryStore.countries().apply(resolver), selected));
            index++;
        }
        for (Resolver resolver : resolverStore.custom()) {
            if (hidden.contains(ResolverStore.normalize(resolver.address))) continue;
            items.add(new ResolverAdapter.Item(discoveryStore.countries().apply(resolver),
                    stored.contains(ResolverStore.normalize(resolver.address))));
        }
        List<String> system = SystemDns.servers(this);
        for (int i = 0; i < system.size() && i < 2; i++) {
            String address = system.get(i);
            if (hidden.contains(ResolverStore.normalize(address))) continue;
            Resolver resolver = new Resolver(i == 0 ? "System DNS" : "System DNS " + (i + 1),
                    address, "device", true);
            items.add(new ResolverAdapter.Item(discoveryStore.countries().apply(resolver),
                    stored.contains(ResolverStore.normalize(address))));
        }
        resolverAdapter.setItems(items);
    }

    private void addCustomResolver() {
        String value = resolverInput.getText().toString().trim();
        if (value.isEmpty()) {
            toast("Enter a resolver address");
            return;
        }
        if (!value.matches("[A-Za-z0-9:._\\-]+") || (!value.contains(".") && !value.contains(":"))) {
            toast("That does not look like an IP address or hostname");
            return;
        }
        Resolver resolver = new Resolver(value, value, "custom", false);
        resolverAdapter.add(resolver, true);
        List<Resolver> custom = new ArrayList<>(resolverStore.custom());
        custom.add(resolver);
        resolverStore.setCustom(custom);
        resolverInput.setText("");
        LogBus.log("INFO", "custom resolver added: " + value);
    }

    private void updateResolverCount() {
        resolverCount.setText(resolverAdapter.selected().size() + "/" + resolverAdapter.size());
    }

    private void setupTargets() {
        List<TargetAdapter.Item> items = new ArrayList<>();
        List<TargetService> targets = Catalog.targets();
        for (int i = 0; i < targets.size(); i++) {
            items.add(new TargetAdapter.Item(targets.get(i), i <= 2));
        }
        items.add(new TargetAdapter.Item(Catalog.customTarget(""), false));
        targetAdapter = new TargetAdapter(items, new TargetAdapter.OnChange() {
            @Override
            public void onChange() {
                updateTargetCount();
            }
        });
        RecyclerView list = findViewById(R.id.target_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(targetAdapter);

        findViewById(R.id.target_custom_use).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                useCustomTarget();
            }
        });
        targetCustomInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    useCustomTarget();
                    return true;
                }
                return false;
            }
        });
        updateTargetCount();
    }

    private void useCustomTarget() {
        String host = targetCustomInput.getText().toString().trim();
        if (host.isEmpty()) {
            toast("Enter a custom hostname");
            return;
        }
        if (!host.matches("[A-Za-z0-9]([A-Za-z0-9._\\-]*[A-Za-z0-9])?") || !host.contains(".")) {
            toast("That does not look like a hostname");
            return;
        }
        int index = targetAdapter.customIndex();
        if (index < 0) return;
        targetAdapter.setCustomTarget(index, Catalog.customTarget(host), true);
        updateTargetCount();
        LogBus.log("INFO", "custom target set: " + host);
    }

    private void updateTargetCount() {
        targetCount.setText(targetAdapter.selectedCount() + " selected");
    }

    private void setupConfig() {
        findViewById(R.id.proto_udp).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tcp = false;
                updateConfigUi();
            }
        });
        findViewById(R.id.proto_tcp).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tcp = true;
                updateConfigUi();
            }
        });
        findViewById(R.id.samples_minus).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                samples = Math.max(3, samples - 1);
                updateConfigUi();
            }
        });
        findViewById(R.id.samples_plus).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                samples = Math.min(30, samples + 1);
                updateConfigUi();
            }
        });
        findViewById(R.id.timeout_minus).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                timeoutMs = Math.max(250, timeoutMs - 250);
                updateConfigUi();
            }
        });
        findViewById(R.id.timeout_plus).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                timeoutMs = Math.min(5000, timeoutMs + 250);
                updateConfigUi();
            }
        });
        findViewById(R.id.workers_minus).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                workers = Math.max(1, workers - 1);
                updateConfigUi();
            }
        });
        findViewById(R.id.workers_plus).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                workers = Math.min(8, workers + 1);
                updateConfigUi();
            }
        });
    }

    private void updateConfigUi() {
        TextView udp = findViewById(R.id.proto_udp);
        TextView tcpView = findViewById(R.id.proto_tcp);
        udp.setBackgroundResource(tcp ? R.drawable.bg_chip_off : R.drawable.bg_chip_on);
        tcpView.setBackgroundResource(tcp ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
        UiSettings.Palette palette = ui.palette();
        udp.setTextColor(tcp ? palette.textDim : palette.text);
        tcpView.setTextColor(tcp ? palette.text : palette.textDim);

        ((TextView) findViewById(R.id.samples_value)).setText(String.valueOf(samples));
        ((TextView) findViewById(R.id.timeout_value))
                .setText(String.format(Locale.US, "%.1fs", timeoutMs / 1000.0));
        ((TextView) findViewById(R.id.workers_value)).setText(String.valueOf(workers));
        ((TextView) findViewById(R.id.config_hint))
                .setText(tcp ? "TCP includes handshake" : "uncached UDP queries");
    }

    private void setupResults() {
        resultsAdapter = new ResultsAdapter(new ResultsAdapter.OnRowClick() {
            @Override
            public void onClick(ResultsAdapter.Row row) {
                showDetail(row);
            }
        });
        resultList.setLayoutManager(new LinearLayoutManager(this));
        resultList.setAdapter(resultsAdapter);
        resultList.setItemAnimator(null);
        resultSort.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSortDialog();
            }
        });
        resultSort.setText("SORT: " + rankProfile.label.toUpperCase(Locale.US));
        if (resultCountry != null) {
            resultCountry.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openCountryFilter();
                }
            });
        }
        if (resultDetect != null) {
            resultDetect.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    detectCountriesNow();
                }
            });
        }
        TextView resolverCountries = findViewById(R.id.resolver_countries);
        if (resolverCountries != null) {
            resolverCountries.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    detectCountriesNow();
                }
            });
        }
        if (resultAi != null) {
            resultAi.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openAiScope();
                }
            });
        }
        if (btnPause != null) {
            btnPause.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!controller.isRunning()) return;
                    if (controller.isPaused()) {
                        controller.resume();
                        paused = false;
                        btnPause.setText("PAUSE");
                        statusText.setText("running");
                        LogBus.log("INFO", "benchmark resumed");
                    } else {
                        controller.pause();
                        paused = true;
                        btnPause.setText("RESUME");
                        statusText.setText("paused");
                        LogBus.log("INFO", "benchmark paused · no new samples are scheduled");
                    }
                }
            });
        }
        btnRun.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startRun();
            }
        });
        btnStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                controller.cancel();
                paused = false;
                if (btnPause != null) btnPause.setText("PAUSE");
                statusText.setText("stopping…");
                LogBus.log("WARN", "stop requested by user");
            }
        });
    }

    private void setupLog() {
        LogBus.addSink(logSink);
        logText.setText(LogBus.dump());
        logMeta.setText(LogBus.size() + " lines");
        findViewById(R.id.log_copy).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copy(getString(R.string.app_name) + " log", LogBus.dump());
            }
        });
        findViewById(R.id.log_clear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                LogBus.clear();
            }
        });
    }

    private void setupAi() {
        aiKey.setText(prefs.getString(PREF_AI_KEY, ""));
        aiModel.setText(prefs.getString(PREF_AI_MODEL, AiClient.DEFAULT_MODEL));
        findViewById(R.id.ai_save).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveAi();
            }
        });
        aiRun.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runAi("all");
            }
        });
        findViewById(R.id.ai_copy).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copy("AI analysis", aiOutput.getText().toString());
            }
        });
    }

    private void saveAi() {
        String key = aiKey.getText().toString().trim();
        String model = aiModel.getText().toString().trim();
        if (model.isEmpty()) model = AiClient.DEFAULT_MODEL;
        prefs.edit().putString(PREF_AI_KEY, key).putString(PREF_AI_MODEL, model).apply();
        aiModel.setText(model);
        aiStatus.setText(key.isEmpty() ? "Key cleared." : "Saved on this device only.");
        LogBus.log("INFO", key.isEmpty() ? "AI key cleared" : "AI key saved locally");
    }

    private void runAi() {
        runAi("all");
    }

    /**
     * Analyses the current rows, which may be partial: a running benchmark streams units
     * into the table and this prompt is built from whatever has been measured so far.
     */
    private void runAi(final String scope) {
        List<ResultRow> rows = visibleRows();
        if (rows.isEmpty()) {
            aiStatus.setText("Run a DNS test first.");
            return;
        }
        List<ResultRow> chosen = rows;
        String label = "all rows in this target (" + rows.size() + ")";
        if ("top".equals(scope)) {
            chosen = new ArrayList<>(rows.subList(0, Math.min(10, rows.size())));
            label = "top " + chosen.size() + " by " + rankProfile.label;
        } else if ("selected".equals(scope)) {
            Set<String> keys = new HashSet<>();
            for (Resolver resolver : resolverAdapter.selected()) keys.add(resolver.key());
            List<ResultRow> picked = new ArrayList<>();
            for (ResultRow row : rows) {
                if (keys.contains(row.resolver.key())) picked.add(row);
            }
            if (picked.isEmpty()) {
                aiStatus.setText("None of the selected resolvers has measurements yet.");
                return;
            }
            chosen = picked;
            label = "selected resolvers (" + picked.size() + ")";
        }
        final String key = aiKey.getText().toString().trim();
        if (key.isEmpty()) {
            aiStatus.setText("Add an OpenRouter key first.");
            return;
        }
        String model = aiModel.getText().toString().trim();
        if (model.isEmpty()) model = AiClient.DEFAULT_MODEL;
        aiRun.setEnabled(false);
        aiStatus.setText(running ? "Requesting analysis of partial results…"
                : "Requesting analysis…");
        aiEmpty.setVisibility(View.GONE);
        aiOutput.setText("");
        final String usedModel = model;
        final String prompt = AiClient.buildPrompt(chosen, currentConditions(),
                (running ? "partial · " : "") + label, rows.size(),
                summary == null ? ui.networkPath() : summary.pathLabel);
        LogBus.log("INFO", "AI analysis requested · " + model + " · " + label);
        AiClient.analyze(key, model, prompt,
                new AiClient.Callback() {
                    @Override
                    public void onResult(final String text, final String error) {
                        uiHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                aiRun.setEnabled(true);
                                if (error != null) {
                                    aiStatus.setText("Failed: " + error);
                                    if (aiOutput.getText().length() == 0) {
                                        aiEmpty.setVisibility(View.VISIBLE);
                                    }
                                    LogBus.log("ERROR", "AI request failed: " + error);
                                    return;
                                }
                                aiOutput.setText(text);
                                aiStatus.setText("Analysis ready · " + usedModel);
                                LogBus.log("INFO", "AI analysis received");
                            }
                        });
                    }
                });
    }

    private void setupTools() {
        findViewById(R.id.btn_customize).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings();
            }
        });
        findViewById(R.id.ai_browse).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openModelBrowser();
            }
        });
        findViewById(R.id.result_export).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportCsv();
            }
        });
        findViewById(R.id.result_history).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHistory();
            }
        });
        View network = findViewById(R.id.btn_network);
        if (network != null) {
            network.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openNetworkReport();
                }
            });
        }
    }

    // ------------------------------------------------------- ranking and discovery

    private void openSortDialog() {
        final RankProfile[] values = RankProfile.values();
        CharSequence[] labels = new CharSequence[values.length];
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i].label + " — " + values[i].description;
            if (values[i] == rankProfile) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Ranking profile")
                .setSingleChoiceItems(labels, checked, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        rankProfile = values[which];
                        dialog.dismiss();
                        if (rankProfile == RankProfile.CUSTOM) {
                            openCustomWeights();
                        } else {
                            refreshAfterRanking();
                            LogBus.log("INFO", "ranking profile: " + rankProfile.label);
                        }
                    }
                })
                .setNegativeButton("CANCEL", null)
                .show();
    }

    private void openCustomWeights() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        column.setPadding(pad, dp(4), pad, 0);
        final EditText median = weightField(column, "median weight", customWeights.median);
        final EditText p95 = weightField(column, "p95 weight", customWeights.p95);
        final EditText jitter = weightField(column, "jitter weight", customWeights.jitter);
        final EditText failure = weightField(column, "failure-rate weight", customWeights.failure);
        final EditText tcpWeight = weightField(column, "TCP weight", customWeights.tcp);
        final EditText confidence = weightField(column, "confidence weight", customWeights.confidence);
        new AlertDialog.Builder(this)
                .setTitle("Custom weights (0–1, higher matters more)")
                .setView(column)
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("APPLY", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        customWeights = RankWeights.of(parseWeight(median), 0, parseWeight(p95),
                                parseWeight(jitter), 0, parseWeight(failure),
                                parseWeight(tcpWeight), parseWeight(confidence));
                        rankProfile = RankProfile.CUSTOM;
                        refreshAfterRanking();
                        LogBus.log("INFO", "custom ranking weights: " + customWeights.describe());
                    }
                })
                .show();
    }

    private EditText weightField(LinearLayout parent, String hint, double value) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setText(String.format(Locale.US, "%.2f", value));
        field.setTextSize(12f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(4);
        parent.addView(field, params);
        return field;
    }

    private double parseWeight(EditText field) {
        try {
            return Math.max(0, Math.min(10, Double.parseDouble(field.getText().toString().trim())));
        } catch (Exception e) {
            return 0;
        }
    }

    private void openCountryFilter() {
        List<ResultRow> rows = visibleRows();
        final List<String> groups = new ArrayList<>();
        for (String group : CountryDirectory.groupsIn(resolversOf(rows))) {
            groups.add(group);
        }
        if (groups.isEmpty()) {
            toast("No countries yet: tap DETECT COUNTRIES or run a discovery scan");
            return;
        }
        final boolean[] checked = new boolean[groups.size()];
        for (int i = 0; i < groups.size(); i++) checked[i] = countryFilter.contains(groups.get(i));
        new AlertDialog.Builder(this)
                .setTitle("Filter by country")
                .setMultiChoiceItems(groups.toArray(new CharSequence[0]), checked,
                        new android.content.DialogInterface.OnMultiChoiceClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which,
                                                boolean isChecked) {
                                checked[which] = isChecked;
                            }
                        })
                .setNeutralButton("ALL", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        countryFilter.clear();
                        updateCountryChip();
                        refreshAfterRanking();
                    }
                })
                .setPositiveButton("APPLY", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        countryFilter.clear();
                        for (int i = 0; i < groups.size(); i++) {
                            if (checked[i]) countryFilter.add(groups.get(i));
                        }
                        updateCountryChip();
                        refreshAfterRanking();
                    }
                })
                .setNegativeButton("CANCEL", null)
                .show();
    }

    /**
     * The chip states both the active filter and how much country data actually exists,
     * so "ALL" can no longer hide a table where nothing was ever detected.
     */
    private void updateCountryChip() {
        if (resultCountry == null) return;
        boolean runActive = controller != null && controller.isRunning();
        boolean monitorActive = countryService != null && countryService.isRunning();
        List<ResultRow> rows = visibleRows();
        int known = 0;
        for (ResultRow row : rows) {
            if (row.resolver != null && row.resolver.hasCountry()) known++;
        }
        String text = countryFilter.isEmpty() ? "COUNTRY: ALL"
                : "COUNTRY: " + countryFilter.size();
        if (!rows.isEmpty()) text += " · " + known + "/" + rows.size() + " known";
        resultCountry.setText(text);
        if (resultDetect != null) {
            if (monitorActive) {
                resultDetect.setText("MONITORING…");
            } else if (runActive) {
                resultDetect.setText("MONITOR · RUN ACTIVE");
            } else {
                resultDetect.setText("MONITOR COUNTRIES");
            }
            resultDetect.setAlpha(runActive && !monitorActive ? 0.45f : 1f);
        }
        TextView resolverCountries = findViewById(R.id.resolver_countries);
        if (resolverCountries != null) {
            resolverCountries.setText(monitorActive ? "…" : "COUNTRIES");
            resolverCountries.setAlpha(runActive && !monitorActive ? 0.45f : 1f);
        }
        resultCountry.setTextColor(countryFilter.isEmpty()
                ? ContextCompat.getColor(this, R.color.text_faint)
                : ContextCompat.getColor(this, R.color.accent));
    }

    /** Test seam: swaps the network-backed detector for a deterministic one. */
    void setCountryServiceForTest(CountryService service) {
        this.countryService = service;
    }

    /** Test seam: takes over the run controller so live result delivery can be observed. */
    void setControllerForTest(RunController replacement) {
        if (replacement == null || replacement == controller) return;
        controller.detach(this);
        controller = replacement;
        controller.attach(this);
    }

    /** Rows on screen when there are any, otherwise the resolvers selected in the list. */
    private List<Resolver> countryCandidates() {
        List<Resolver> resolvers = new ArrayList<>();
        for (ResultRow row : visibleRows()) {
            if (row.resolver != null) resolvers.add(row.resolver);
        }
        if (resolvers.isEmpty()) resolvers = resolverAdapter.selected();
        return resolvers;
    }

    /** Standalone action: the country monitor for the rows on screen (or the selection). */
    private void detectCountriesNow() {
        final List<Resolver> resolvers = countryCandidates();
        if (resolvers.isEmpty()) {
            toast("Select at least one resolver first");
            return;
        }
        if (countryService == null) return;
        if (controller != null && controller.isRunning()) {
            // Geo traffic must never overlap latency sampling: that overlap was the 2.3.1 bug.
            toast("Stop the benchmark before monitoring countries");
            return;
        }
        if (countryService.isRunning()) {
            toast("Country detection is already running");
            return;
        }
        openCountryMonitor(resolvers);
    }

    /** Shows the plan first, then lets the user start, stop or force a refresh. */
    private void openCountryMonitor(final List<Resolver> resolvers) {
        if (countryService == null) return;
        CountryMonitor.Plan plan = countryService.plan(resolvers, false);
        if (countryDialog != null && countryDialog.isShowing()) countryDialog.dismiss();
        countryDialog = new CountryMonitorDialog(this, ui, plan.summary(), true, "",
                new CountryMonitorDialog.Listener() {
                    @Override
                    public void onStart(boolean forceRefresh) {
                        startCountryDetection(resolvers, forceRefresh,
                                forceRefresh ? "manual refresh" : "country monitor");
                    }

                    @Override
                    public void onCancelRun() {
                        if (countryService != null) countryService.cancel();
                    }
                });
        countryDialog.show();
        if (countryDialog.getWindow() != null) {
            ThemeApplier.applyAppearance(countryDialog.getWindow().getDecorView(), ui);
        }
    }

    /**
     * Runs country detection for the resolvers of the current benchmark—or for the monitor
     * —on its own thread. It never touches the probe pool, so DNS measurements and
     * Pause/Stop are unaffected.
     */
    private void startCountryDetection(final List<Resolver> resolvers, final boolean forceRefresh,
                                       final String reason) {
        if (countryService == null || countryService.isRunning()) return;
        LogBus.log("INFO", "country detection requested · " + reason + " · "
                + resolvers.size() + " resolvers" + (forceRefresh ? " · forced refresh" : ""));
        updateCountryChip();
        countryService.start(resolvers, CountryService.DEFAULT_LIMIT, forceRefresh,
                new CountryService.Listener() {
            @Override
            public void onStart(final int total, final int cached) {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        updateCountryChip();
                        if (cached > 0) toast(cached + " countries reused from cache");
                    }
                });
            }

            @Override
            public void onVerdict(final Resolver resolver, final CountryVerdict verdict,
                                  final boolean cached) {
                // Staged, not written per lookup: the store flushes in batches and on finish.
                if (discoveryStore != null) discoveryStore.stage(verdict);
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        updateCountryChip();
                        if (resultsAdapter != null) resultsAdapter.notifyCountryChanged();
                    }
                });
            }

            @Override
            public void onProgress(final int processed, final int total, final int known,
                                   final int unknown, final int failed, final int skipped,
                                   final int remaining) {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed() || countryDialog == null) return;
                        countryDialog.setProgress(processed, total, known, unknown, failed,
                                skipped, remaining);
                    }
                });
            }

            @Override
            public void onFinished(final int known, final int unknown, final boolean cancelled) {
                if (discoveryStore != null) discoveryStore.flushCountries();
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        updateCountryChip();
                        refreshAfterRanking();
                        if (countryDialog != null && countryDialog.isShowing()) {
                            countryDialog.setFinished(known, unknown, 0, 0, cancelled);
                        }
                        toast("Country detection " + (cancelled ? "stopped" : "done")
                                + " · " + known + " detected · " + unknown + " unknown");
                    }
                });
            }
        });
    }

    private List<Resolver> resolversOf(List<ResultRow> rows) {
        List<Resolver> out = new ArrayList<>();
        for (ResultRow row : rows) out.add(row.resolver);
        return out;
    }

    /** Rows currently in the table, in the active ranking order. */
    private List<ResultRow> visibleRows() {
        List<ResultRow> out = new ArrayList<>();
        for (ResultsAdapter.Row row : displayedRows) out.add(row.data);
        return out;
    }

    private void openAiScope() {
        CharSequence[] options = {"All rows in this target",
                "Top 10 by " + rankProfile.label, "Only the resolvers I selected"};
        new AlertDialog.Builder(this)
                .setTitle("Analyse with AI")
                .setItems(options, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        runAi(which == 1 ? "top" : which == 2 ? "selected" : "all");
                    }
                })
                .setNegativeButton("CANCEL", null)
                .show();
    }

    private void openDiscovery() {
        if (running) {
            toast("Stop the running test first");
            return;
        }
        List<TargetService> targets = targetAdapter.selected();
        final TargetService target = targets.isEmpty() ? Catalog.targets().get(0) : targets.get(0);
        BenchmarkConfig probeConfig = new BenchmarkConfig(tcp, samples, timeoutMs, workers,
                false, true, 0, "AUTO", null);
        discoveryDialog = new DiscoveryDialog(this, ui, discoveryStore,
                resolverAdapter.selected(), target, probeConfig,
                new DiscoveryDialog.Listener() {
                    @Override
                    public void onAddResolvers(List<Resolver> resolvers) {
                        addDiscovered(resolvers);
                    }

                    @Override
                    public void onCopy(String label, String text) {
                        copy(label, text);
                    }

                    @Override
                    public void onOutcome(com.onlyicing.dnsconsole.engine.ScanSession.Outcome outcome) {
                        LogBus.log("INFO", "discovery: " + outcome.summary());
                        refreshNetworkState();
                    }
                });
        discoveryDialog.show();
        ThemeApplier.applyAppearance(discoveryDialog.getWindow().getDecorView(), ui);
    }

    private void addDiscovered(List<Resolver> resolvers) {
        if (resolvers.isEmpty()) return;
        List<Resolver> custom = new ArrayList<>(resolverStore.custom());
        Set<String> known = new HashSet<>();
        for (Resolver resolver : custom) known.add(ResolverStore.normalize(resolver.address));
        Set<String> selection = new HashSet<>();
        Set<String> stored = resolverStore.selection();
        if (stored != null) selection.addAll(stored);
        for (Resolver resolver : resolverAdapter.selected()) {
            selection.add(ResolverStore.normalize(resolver.address));
        }
        int added = 0;
        for (Resolver resolver : resolvers) {
            String key = ResolverStore.normalize(resolver.address);
            selection.add(key);
            if (!known.add(key)) continue;
            custom.add(resolver);
            added++;
        }
        resolverStore.setCustom(custom);
        resolverStore.setSelection(selection);
        rebuildResolverItems();
        updateResolverCount();
        LogBus.log("INFO", "discovery added " + added + " resolvers to the app list");
        toast(added + " resolvers added");
    }

    private void openSettings() {
        settingsDialog = new SettingsDialog(this, ui, new SettingsDialog.Listener() {
            @Override
            public void onAppearanceChanged() {
                applyCustomization();
            }

            @Override
            public void onRequestFont(SettingsDialog dialog) {
                pickFont();
            }
        });
        settingsDialog.show();
    }

    /**
     * Repaints the live view tree from the current settings. No Activity recreation: the
     * workspace, the navigation rail, the open settings dialog and the network report all
     * update in place.
     */
    private void applyCustomization() {
        ThemeApplier.applyFull(this, ui);
        if (resolverAdapter != null) resolverAdapter.notifyDataSetChanged();
        if (targetAdapter != null) targetAdapter.notifyDataSetChanged();
        if (resultsAdapter != null) resultsAdapter.notifyDataSetChanged();
        // Both dialogs repaint from the same settings: the customization hub rebuilds its own
        // preview, the network report re-reads the data and re-themes itself.
        if (networkReport != null && networkReport.isShowing()) updateNetworkReportData();
    }

    /** Network path selection: the chips here decide how the next run is routed. */
    private void setupNetworkPath() {
        int[] ids = {R.id.path_auto, R.id.path_vpn, R.id.path_direct, R.id.path_compare};
        String[] values = {"AUTO", "VPN", "DIRECT", "COMPARE"};
        for (int i = 0; i < ids.length; i++) {
            final String value = values[i];
            View chip = findViewById(ids[i]);
            if (chip == null) continue;
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ui.setNetworkPath(value);
                    updatePathChips();
                    refreshNetworkState();
                    LogBus.log("INFO", "network path selected: " + value);
                }
            });
        }
        updatePathChips();
    }

    private void updatePathChips() {
        int[] ids = {R.id.path_auto, R.id.path_vpn, R.id.path_direct, R.id.path_compare};
        String[] values = {"AUTO", "VPN", "DIRECT", "COMPARE"};
        String current = ui.networkPath();
        for (int i = 0; i < ids.length; i++) {
            TextView chip = findViewById(ids[i]);
            if (chip == null) continue;
            boolean on = values[i].equalsIgnoreCase(current);
            chip.setBackgroundResource(on ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
            chip.setTextColor(ui.palette().accent);
            chip.setAlpha(on ? 1f : 0.75f);
            ThemeApplier.applyAppearance(chip, ui);
        }
    }

    /** Scans the networks off the main thread and shows what is actually available. */
    private void refreshNetworkState() {
        final TextView state = findViewById(R.id.path_state);
        if (state != null) state.setText("scanning…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final NetworkFacts facts = NetworkScanner.scan(MainActivity.this);
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        lastFacts = facts;
                        if (state != null) state.setText(networkLine(facts, ui.networkPath()));
                        updateNetworkReportData();
                    }
                });
            }
        }, "net-scan").start();
    }

    private static String networkLine(NetworkFacts facts, String path) {
        if (facts == null || !facts.available) {
            return "network state unavailable" + (facts == null || facts.reason.isEmpty()
                    ? "" : " (" + facts.reason + ")");
        }
        NetworkPath requested = NetworkPath.fromId(path);
        if (requested == NetworkPath.COMPARE) {
            return (facts.hasVpn() ? "VPN ok" : "no VPN")
                    + " · " + (facts.hasDirect() ? "direct ok" : "no direct");
        }
        if (requested == NetworkPath.VPN) {
            NetworkFacts.PathInfo vpn = facts.vpn();
            return vpn == null ? "VPN: unavailable" : "VPN: " + vpn.mtuText();
        }
        if (requested == NetworkPath.DIRECT) {
            NetworkFacts.PathInfo direct = facts.direct();
            return direct == null ? "Direct: unavailable" : "Direct: " + direct.describe();
        }
        return facts.summary();
    }

    private void pickFont() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype"});
        startActivityForResult(intent, REQ_IMPORT_FONT);
    }

    /** Copies the chosen TTF/OTF into app-private storage and verifies it can be loaded. */
    private void importFont(Uri uri) {
        InputStream in = null;
        FileOutputStream out = null;
        try {
            File dir = new File(getFilesDir(), "fonts");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                toast("Could not create the font directory");
                return;
            }
            String name = uri.getLastPathSegment();
            if (name == null || name.trim().isEmpty()) name = "imported-font";
            File file = new File(dir, name.replaceAll("[^A-Za-z0-9._-]", "_"));
            in = getContentResolver().openInputStream(uri);
            if (in == null) {
                toast("Could not read that font");
                return;
            }
            out = new FileOutputStream(file);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            out.close();
            out = null;
            android.graphics.Typeface typeface = android.graphics.Typeface.createFromFile(file);
            if (typeface == null) throw new IllegalStateException("unreadable font");
            ui.setCustomFont(file.getAbsolutePath(), name);
            ui.setFontFamily("custom");
            if (settingsDialog != null && settingsDialog.isShowing()) settingsDialog.refreshAppearance();
            applyCustomization();
            LogBus.log("INFO", "font imported: " + name + " (" + file.length() + " bytes)");
            toast("Font imported: " + name);
        } catch (Exception e) {
            LogBus.log("ERROR", "font import failed: " + e);
            toast("Could not import that font");
        } finally {
            try {
                if (out != null) out.close();
            } catch (Exception ignored) {
            }
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void openNetworkReport() {
        networkReport = new NetworkReportDialog(this, ui, new NetworkReportDialog.Listener() {
            @Override
            public void onMeasureMtu(NetworkPath path) {
                measureMtu(path);
            }

            @Override
            public void onRunCompare() {
                if (running) {
                    toast("A test is already running");
                    return;
                }
                networkReport.dismiss();
                ui.setNetworkPath("COMPARE");
                updatePathChips();
                startRun();
            }

            @Override
            public void onRunBufferbloat() {
                openBufferbloat();
            }

            @Override
            public void onCopy(String label, String text) {
                copy(label, text);
            }
        });
        updateNetworkReportData();
        networkReport.show();
        Anim.windowEnter(networkReport.getWindow(), ui.animationDuration());
    }

    private void updateNetworkReportData() {
        if (networkReport == null) return;
        List<RunSummary> runs = controller.runs();
        for (RunController.Attempt attempt : controller.attempts()) {
            if (attempt.path == NetworkPath.VPN) {
                vpnPathState = attempt.label + (attempt.detail.isEmpty() ? "" : " · " + attempt.detail);
            } else if (attempt.path == NetworkPath.DIRECT) {
                directPathState = attempt.label + (attempt.detail.isEmpty() ? "" : " · " + attempt.detail);
            }
        }
        ComparisonReport comparison = controller.comparison();
        String context = summary == null ? "" : summary.pathLabel;
        networkReport.update(lastFacts, comparison, vpnMtu, directMtu, vpnPathState, directPathState,
                runs, context);
        networkReport.setBufferbloat(lastBufferbloat, history.bufferbloat());
    }

    /**
     * Opens the loaded-latency test on the selected path. The path is bound for real
     * (verified with a TCP handshake before any traffic is generated) and released when the
     * measurement finishes.
     */
    private void openBufferbloat() {
        final NetworkPath requested = NetworkPath.fromId(ui.networkPath());
        final List<TargetService> chosen = targetAdapter.selected();
        final String host = chosen.isEmpty() || chosen.get(0).hosts.isEmpty()
                ? "www.cloudflare.com" : chosen.get(0).primaryHost();
        final int port = chosen.isEmpty() ? 443 : chosen.get(0).port;
        toast("Binding " + requested.id + " for the loaded-latency test…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                NetworkFacts facts = NetworkScanner.scan(MainActivity.this);
                final NetworkPath resolved = requested;
                final PathRoute route = PathRoute.bind(MainActivity.this, facts, resolved, host,
                        port, 1500);
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!route.usable()) {
                            toast(resolved.id + " unavailable · " + route.detail);
                            LogBus.log("WARN", "bufferbloat: " + resolved.id
                                    + " unavailable · " + route.detail);
                            route.release();
                            return;
                        }
                        if (bloatRoute != null) bloatRoute.release();
                        bloatRoute = route;
                        BufferbloatConfig config = BufferbloatConfig.defaults(host, port, route);
                        bloatDialog = new BufferbloatDialog(MainActivity.this, ui, config,
                                new BufferbloatDialog.Listener() {
                                    @Override
                                    public void onCopy(String label, String text) {
                                        copy(label, text);
                                    }

                                    @Override
                                    public void onFinished(BufferbloatAnalyzer.Result result) {
                                        lastBufferbloat = result;
                                        history.addBufferbloat(result);
                                        LogBus.log("INFO", "bufferbloat " + resolved.id + " · "
                                                + result.summaryLine());
                                        updateNetworkReportData();
                                        if (bloatRoute != null) {
                                            bloatRoute.release();
                                            bloatRoute = null;
                                        }
                                    }
                                });
                        bloatDialog.show();
                        ThemeApplier.applyAppearance(bloatDialog.getWindow().getDecorView(), ui);
                    }
                });
            }
        }, "bufferbloat-bind").start();
    }

    /**
     * Runs the MTU payload sweep on one path. The binding is real and released afterwards;
     * a path that cannot be bound produces a documented Unavailable state, not a number.
     */
    private void measureMtu(final NetworkPath path) {
        if (!path.isRoute()) {
            toast("Choose VPN or DIRECT for an MTU measurement");
            return;
        }
        toast("Measuring " + path.id + " MTU…");
        final List<TargetService> targets = targetAdapter.selected();
        final String host = targets.isEmpty() || targets.get(0).hosts.isEmpty()
                ? "www.cloudflare.com" : targets.get(0).primaryHost();
        final List<Resolver> selected = resolverAdapter.selected();
        final Resolver resolver = selected.isEmpty() ? Catalog.resolvers().get(0) : selected.get(0);
        new Thread(new Runnable() {
            @Override
            public void run() {
                NetworkFacts facts = NetworkScanner.scan(MainActivity.this);
                final PathRoute route = PathRoute.bind(MainActivity.this, facts, path, host, 443, 1200);
                final MtuDiagnostics.Result result;
                if (!route.usable()) {
                    result = MtuDiagnostics.unknown(route.label, host, route.detail);
                } else {
                    DnsProber prober = new DnsProber();
                    int localMtu = route.info == null ? 0 : route.info.mtu;
                    String source = route.info == null ? "" : route.info.mtuSource + " via "
                            + (route.info.iface == null ? "unknown interface" : route.info.iface);
                    result = MtuDiagnostics.measure(route.label, resolver.address + " · " + host,
                            MtuDiagnostics.familyOf(resolver.address), localMtu, source,
                            new MtuDiagnostics.SizeProbe() {
                                @Override
                                public DnsProber.SizeProbe probe(int bytes) {
                                    return prober.probeSize(resolver, host, bytes, 1200);
                                }
                            }, DnsProber.MTU_PROBE_SIZES);
                    prober.closeAll();
                }
                route.release();
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (path == NetworkPath.VPN) vpnMtu = result;
                        else directMtu = result;
                        LogBus.log("INFO", "MTU " + path.id + " · " + result.describe());
                        updateNetworkReportData();
                        toast(path.id + " MTU: " + (result.effectiveMtu() > 0
                                ? result.effectiveMtu() + " bytes" : "unavailable"));
                    }
                });
            }
        }, "mtu-probe").start();
    }

    private void openModelBrowser() {
        String current = prefs.getString(PREF_AI_MODEL, AiClient.DEFAULT_MODEL);
        String key = prefs.getString(PREF_AI_KEY, "");
        ModelBrowserDialog dialog = new ModelBrowserDialog(this, ui, current, key, new ModelBrowserDialog.Listener() {
            @Override
            public void onSelect(String provider, String id, String name) {
                prefs.edit().putString(PREF_AI_MODEL, id).apply();
                aiModel.setText(id);
                aiStatus.setText(name + " selected · " + provider);
                LogBus.log("INFO", "AI model selected: " + id);
            }
        });
        dialog.show();
        ThemeApplier.applyAppearance(dialog.getWindow().getDecorView(), ui);
    }

    private void openDnsManager() {
        Set<String> chosen = new HashSet<>();
        for (Resolver resolver : resolverAdapter.selected()) {
            chosen.add(ResolverStore.normalize(resolver.address));
        }
        dnsManager = new DnsManagerDialog(this, resolverStore, ui, chosen,
                new DnsManagerDialog.Listener() {
                    @Override
                    public void onApply(List<Resolver> custom, Set<String> hidden,
                                        Set<String> selection) {
                        resolverStore.setCustom(custom);
                        resolverStore.setHidden(hidden);
                        resolverStore.setSelection(selection);
                        rebuildResolverItems();
                        updateResolverCount();
                        LogBus.log("INFO", "resolver list updated · " + selection.size()
                                + " selected · " + custom.size() + " custom");
                    }

                    @Override
                    public void onRequestFile(DnsManagerDialog dialog) {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("*/*");
                        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                                "text/plain", "text/csv", "application/json"});
                        startActivityForResult(intent, REQ_IMPORT_LIST);
                    }
                });
        dnsManager.show();
        ThemeApplier.applyAppearance(dnsManager.getWindow().getDecorView(), ui);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_IMPORT_FONT) {
            Uri fontUri = data.getData();
            if (fontUri != null) importFont(fontUri);
            return;
        }
        if (requestCode != REQ_IMPORT_LIST) return;
        Uri uri = data.getData();
        if (uri == null || dnsManager == null) return;
        String text = readText(uri);
        if (text == null) {
            toast("Could not read that file");
            return;
        }
        String name = uri.getLastPathSegment();
        if (name == null) name = "import";
        dnsManager.importText(name, text);
        LogBus.log("INFO", "imported DNS list from " + name);
    }

    private String readText(Uri uri) {
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toString("UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * Exports exactly what the table shows, including a partial run and the active country
     * filter, with the ranking profile and its score.
     */
    private void exportCsv() {
        if (displayedRows.isEmpty() && (summary == null || summary.isEmpty())) {
            toast("Run a test first");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("profile,target,hosts,resolver,address,country,country_confidence,")
                .append("median_ms,mean_ms,p95_ms,min_ms,")
                .append("max_ms,stddev_ms,jitter_ms,cv,samples,failures,success_pct,")
                .append("tcp_ms,confidence_pct,score,rank,country_rank,eligible\n");
        for (ResultsAdapter.Row shown : displayedRows) {
            ResultRow row = shown.data;
            sb.append(csv(rankProfile.label)).append(',')
                    .append(csv(row.target.key)).append(',')
                    .append(csv(join(row.hosts))).append(',')
                    .append(csv(row.resolver.name)).append(',')
                    .append(csv(row.resolver.address)).append(',')
                    .append(csv(row.resolver.hasCountry() ? row.resolver.countryCode : "")).append(',')
                    .append(csv(row.resolver.countryConfidence)).append(',')
                    .append(num(row.median)).append(',')
                    .append(num(row.mean)).append(',')
                    .append(num(row.p95)).append(',')
                    .append(num(row.min)).append(',')
                    .append(num(row.max)).append(',')
                    .append(num(row.stddev)).append(',')
                    .append(num(row.jitter)).append(',')
                    .append(String.format(Locale.US, "%.2f", row.cv)).append(',')
                    .append(row.samples.size()).append(',')
                    .append(row.failures).append(',')
                    .append(num(row.successRate * 100)).append(',')
                    .append(row.tcpMs > 0 ? num(row.tcpMs) : "").append(',')
                    .append(Ranking.confidencePercent(row)).append(',')
                    .append(String.format(Locale.US, "%.3f", row.score)).append(',')
                    .append(row.rank).append(',')
                    .append(row.countryRank).append(',')
                    .append(row.eligible ? "yes" : "no").append('\n');
        }
        copy(getString(R.string.app_name) + " results CSV", sb.toString());
    }

    private static String num(double value) {
        return String.format(Locale.US, "%.1f", value);
    }

    private static String csv(String value) {
        String text = value == null ? "" : value;
        if (text.contains(",") || text.contains("\"")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    private void showHistory() {
        List<HistoryStore.Entry> entries = history.all();
        if (entries.isEmpty()) {
            toast("No runs recorded yet");
            return;
        }
        CharSequence[] labels = new CharSequence[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            HistoryStore.Entry entry = entries.get(i);
            HistoryStore.Row best = entry.best();
            String detail = best == null ? "no successful rows"
                    : best.name + " · " + num(best.median) + " ms";
            labels[i] = entry.when() + "\n" + entry.transport + " · " + entry.samples
                    + " samples · " + entry.rows.size() + " resolvers · " + detail;
        }
        new AlertDialog.Builder(this)
                .setTitle("Test history")
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        openHistoryEntry(entries, which);
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    /** One recorded run: copy it, or compare it against the run recorded before it. */
    private void openHistoryEntry(final List<HistoryStore.Entry> entries, final int index) {
        final HistoryStore.Entry entry = entries.get(index);
        final boolean hasPrevious = index + 1 < entries.size();
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(entry.when() + " · " + entry.transport)
                .setMessage(describeRun(entry))
                .setPositiveButton("COPY", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        copy(getString(R.string.app_name) + " run", describeRun(entry));
                    }
                });
        if (hasPrevious) {
            builder.setNeutralButton("COMPARE", new android.content.DialogInterface.OnClickListener() {
                @Override
                public void onClick(android.content.DialogInterface dialog, int which) {
                    String report = HistoryStore.compare(entry, entries.get(index + 1));
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Run comparison")
                            .setMessage(report)
                            .setPositiveButton("COPY", new android.content.DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(android.content.DialogInterface d, int w) {
                                    copy("Run comparison", report);
                                }
                            })
                            .setNegativeButton("CLOSE", null)
                            .show();
                }
            });
        }
        builder.setNegativeButton("CLOSE", null).show();
    }

    private String describeRun(HistoryStore.Entry entry) {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.app_name)).append(" run · ").append(entry.when()).append('\n')
                .append(entry.transport).append(" · ").append(entry.samples)
                .append(" samples · target ").append(entry.targetName).append('\n');
        if (entry.cancelled) sb.append("cancelled before completion\n");
        sb.append("rank,resolver,address,median_ms,jitter_ms,failures_pct\n");
        for (HistoryStore.Row row : entry.rows) {
            sb.append(row.rank).append(',').append(csv(row.name)).append(',')
                    .append(csv(row.address)).append(',')
                    .append(num(row.median)).append(',')
                    .append(num(row.jitter)).append(',')
                    .append(num(row.failPct)).append('\n');
        }
        return sb.toString();
    }

    private void startRun() {
        if (running) return;
        List<Resolver> resolvers = resolverAdapter.selected();
        List<TargetService> targets = targetAdapter.selected();
        if (resolvers.isEmpty()) {
            toast("Select at least one resolver");
            return;
        }
        if (targets.isEmpty()) {
            toast("Select at least one target");
            return;
        }
        for (TargetService target : targets) {
            if (target.hosts.isEmpty()) {
                toast("Enter a hostname for the custom target");
                return;
            }
        }
        CheckBox connect = findViewById(R.id.connect_toggle);
        String pathId = ui.networkPath();
        BenchmarkConfig config = new BenchmarkConfig(tcp, samples, timeoutMs, workers,
                connect.isChecked(), 0, pathId, null);

        activeTargetKey = targets.get(0).key;
        summary = null;
        resultsAdapter.setRows(new ArrayList<ResultsAdapter.Row>());
        resultEmpty.setText("Collecting samples…");
        resultEmpty.setVisibility(View.VISIBLE);
        buildTabs(targets);
        setRunningUi(true);
        LogBus.log("INFO", "UI: starting " + config.transportLabel() + " benchmark · "
                + resolvers.size() + " resolvers × " + targets.size() + " targets · path " + pathId);
        refreshNetworkState();
        controller.start(config, pathId, resolvers, targets);
    }

    private void restoreState() {
        summary = controller.summary();
        if (controller.isRunning()) {
            setRunningUi(true);
            updateProgress(controller.completed(), controller.total());
            List<UnitResult> units = controller.units();
            if (activeTargetKey == null && !units.isEmpty()) {
                activeTargetKey = units.get(0).target.key;
            }
            if (activeTargetKey != null) {
                buildTabsFromUnits(units, activeTargetKey);
                refreshRows(units, activeTargetKey);
            }
        } else if (summary != null) {
            setRunningUi(false);
            if (activeTargetKey == null || summary.target(activeTargetKey) == null) {
                activeTargetKey = summary.targets.isEmpty() ? null : summary.targets.get(0).key;
            }
            buildTabs(summary.targets);
            refreshResults();
            updateMetrics();
            targetAdapter.setSummary(summary);
            ThemeApplier.setStatusDot(statusDot, ui, summary.isEmpty() ? "idle" : "ok");
            statusText.setText(summary.cancelled ? "cancelled" : "done");
            aiStatus.setText(summary.isEmpty() ? "No analysis yet."
                    : "Last run ready · " + summary.units.size() + " units");
        } else {
            setRunningUi(false);
            updateMetrics();
        }
    }

    private void setRunningUi(boolean value) {
        running = value;
        btnRun.setEnabled(!value);
        btnRun.setAlpha(value ? 0.45f : 1f);
        btnStop.setVisibility(value ? View.VISIBLE : View.GONE);
        if (btnPause != null) {
            btnPause.setVisibility(value ? View.VISIBLE : View.GONE);
            if (!value) {
                btnPause.setText("PAUSE");
                paused = false;
            }
        }
        progressBar.setVisibility(value ? View.VISIBLE : View.INVISIBLE);
        ThemeApplier.setStatusDot(statusDot, ui, value ? "run" : "idle");
        statusText.setText(value ? "running" : "ready");
        if (value) {
            progressBar.setProgress(0);
            progressText.setText("0/0");
            resultEmpty.setText("Collecting samples…");
            resultEmpty.setVisibility(View.VISIBLE);
        }
    }

    private void updateProgress(int completed, int total) {
        int pct = total <= 0 ? 0 : (int) Math.round(100.0 * completed / total);
        progressBar.setProgress(pct);
        progressText.setText(completed + "/" + total);
    }

    @Override
    public void onEta(final long etaMs, final int inFlight) {
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                int done = controller.completed();
                int all = controller.total();
                String eta = etaMs <= 0 ? "" : " · ~" + Math.max(1, etaMs / 1000) + "s left";
                progressText.setText(done + "/" + all + eta);
            }
        });
    }

    @Override
    public void onAttempt(RunController.Attempt attempt) {
        if (attempt.path == NetworkPath.VPN) {
            vpnPathState = attempt.label + (attempt.detail.isEmpty() ? "" : " · " + attempt.detail);
        } else if (attempt.path == NetworkPath.DIRECT) {
            directPathState = attempt.label + (attempt.detail.isEmpty() ? "" : " · " + attempt.detail);
        }
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                updateNetworkReportData();
            }
        });
    }

    private void buildTabsFromUnits(List<UnitResult> units, String selectedKey) {
        List<TargetService> targets = new ArrayList<>();
        for (UnitResult unit : units) {
            boolean known = false;
            for (TargetService target : targets) {
                if (target.key.equals(unit.target.key)) {
                    known = true;
                    break;
                }
            }
            if (!known) targets.add(unit.target);
        }
        buildTabs(targets);
    }

    private void buildTabs(final List<TargetService> targets) {
        resultTabs.removeAllViews();
        for (final TargetService target : targets) {
            TextView chip = new TextView(this);
            boolean active = target.key.equals(activeTargetKey);
            chip.setText(target.name);
            chip.setTextSize(8.5f);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(8), 0, dp(8), 0);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(23));
            params.setMarginEnd(dp(4));
            chip.setLayoutParams(params);
            chip.setBackgroundResource(active ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
            UiSettings.Palette palette = ui.palette();
            chip.setTextColor(active ? palette.text : palette.textDim);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeTargetKey = target.key;
                    buildTabs(targets);
                    if (summary != null) {
                        refreshResults();
                    } else {
                        refreshRows(controller.units(), target.key);
                    }
                    updateMetrics();
                }
            });
            resultTabs.addView(chip);
        }
    }

    private void refreshResults() {
        if (summary == null) {
            resultsAdapter.setRows(new ArrayList<ResultsAdapter.Row>());
            resultCount.setText("—");
            if (!running) resultEmpty.setVisibility(View.VISIBLE);
            return;
        }
        refreshRows(summary.units, activeTargetKey);
    }

    private void refreshRows(List<UnitResult> units, String targetKey) {
        if (targetKey == null) return;
        List<ResultRow> rows = RunSummary.rowsFor(units, targetKey);
        if (!countryFilter.isEmpty()) {
            List<ResultRow> filtered = new ArrayList<>();
            for (ResultRow row : rows) {
                if (countryFilter.contains(Ranking.groupOf(row))) filtered.add(row);
            }
            rows = filtered;
        }
        rows = Ranking.rank(rows, rankProfile, weightsForProfile(), currentConditions());
        List<ResultsAdapter.Row> out = new ArrayList<>();
        for (ResultRow row : rows) {
            EdgeResult edge = summary == null ? null : summary.edgeFor(row.target.key);
            out.add(new ResultsAdapter.Row(row,
                    edge != null && edge.hasMeasurement() ? edge.median : 0));
        }
        displayedRows = out;
        resultsAdapter.setRows(out);
        resultEmpty.setVisibility(out.isEmpty() ? View.VISIBLE : View.GONE);
        if (out.isEmpty()) resultEmpty.setText(running
                ? "Collecting samples…" : "Run a test to compare resolvers.");
        if (summary != null) {
            resultCount.setText(out.size() + " rows · "
                    + (summary.cancelled ? "cancelled" : Math.round(summary.durationMs / 1000.0) + "s"));
        } else {
            resultCount.setText(out.size() + " rows");
        }
        updateCountryChip();
    }

    /** Weights for the active profile; the custom profile uses the user's sliders. */
    private RankWeights weightsForProfile() {
        return rankProfile == RankProfile.CUSTOM ? customWeights
                : RankProfile.defaultWeights(rankProfile);
    }

    private String currentConditions() {
        if (summary != null) return summary.conditions();
        return (tcp ? "TCP" : "UDP") + " · " + ui.networkPath() + " · "
                + timeoutMs + " ms timeout";
    }

    private void refreshAfterRanking() {
        resultSort.setText("SORT: " + rankProfile.label.toUpperCase(Locale.US));
        if (summary != null && !running) {
            refreshResults();
        } else if (activeTargetKey != null) {
            refreshRows(controller.units(), activeTargetKey);
        } else {
            refreshResults();
        }
        updateMetrics();
    }

    private void updateMetrics() {
        if (summary == null || activeTargetKey == null) {
            metricBestValue.setText("—");
            metricBestSub.setText("no run yet");
            metricDnsValue.setText("—");
            metricDnsSub.setText("");
            metricEdgeValue.setText("—");
            metricEdgeSub.setText("");
            metricLossValue.setText("—");
            metricLossSub.setText("");
            return;
        }
        List<ResultRow> rows = summary.rowsFor(activeTargetKey);
        ResultRow best = Ranking.best(rows);
        if (best == null) {
            metricBestValue.setText("none eligible");
            metricBestSub.setText("none passed ranking");
            metricDnsValue.setText("—");
            metricDnsSub.setText("");
            metricLossValue.setText("—");
            metricLossSub.setText("");
        } else {
            metricBestValue.setText(best.resolver.name);
            metricBestSub.setText(best.resolver.address + " · #1/" + rows.size());
            metricDnsValue.setText(ms(best.median));
            metricDnsSub.setText("p95 " + num(best.p95));
            metricLossValue.setText(failPct(best) + "%");
            metricLossSub.setText(best.spikes + " spikes");
        }
        EdgeResult edge = summary.edgeFor(activeTargetKey);
        if (edge != null && edge.hasMeasurement()) {
            metricEdgeValue.setText(ms(edge.median));
            metricEdgeSub.setText(edge.address == null ? "TCP " + edge.port : edge.address);
        } else if (edge != null) {
            metricEdgeValue.setText("—");
            metricEdgeSub.setText(edge.error == null ? "unreachable" : edge.error);
        } else {
            metricEdgeValue.setText("—");
            metricEdgeSub.setText("not measured");
        }
    }

    private void showDetail(ResultsAdapter.Row row) {
        ResultRow data = row.data;
        StringBuilder sb = new StringBuilder();
        sb.append(data.resolver.name).append("  ·  ").append(data.resolver.address).append('\n');
        sb.append("Target: ").append(data.target.name).append('\n');
        sb.append("Hosts: ").append(join(data.hosts)).append('\n');
        sb.append("Verification: ")
                .append(data.verifiedHosts == data.hostCount
                        ? "answer received" + (data.verifiedAddress == null ? "" : " (" + data.verifiedAddress + ")")
                        : data.verifiedHosts + "/" + data.hostCount + " hosts answered")
                .append('\n');
        sb.append("Attempts: ").append(data.attempts()).append(" · failed: ")
                .append(data.failures).append(" (").append(failPct(data)).append("%)\n");
        sb.append("Min / median / mean: ").append(ms(data.min)).append(" / ")
                .append(ms(data.median)).append(" / ").append(ms(data.mean)).append('\n');
        sb.append("p95 / max: ").append(ms(data.p95)).append(" / ").append(ms(data.max)).append('\n');
        sb.append("Jitter (consecutive): ").append(ms(data.jitter))
                .append(" · std dev ").append(ms(data.stddev)).append('\n');
        sb.append("Spikes: ").append(data.spikes).append('\n');
        sb.append("Samples: ").append(samplesText(data.samples)).append('\n');
        EdgeResult edge = summary == null ? null : summary.edgeFor(data.target.key);
        if (edge != null) {
            sb.append("\nEndpoint (independent of DNS):\n");
            if (edge.hasMeasurement()) {
                sb.append(edge.address).append(" · TCP ").append(edge.port).append(" · median ")
                        .append(ms(edge.median)).append(" · jitter ").append(ms(edge.jitter))
                        .append(" · failed ").append((int) Math.round(100.0 - edge.successRate * 100.0))
                        .append("%\n");
            } else {
                sb.append("unreachable").append(edge.error == null ? "" : ": " + edge.error).append('\n');
            }
        }
        sb.append('\n');
        if (data.eligible) {
            sb.append("Rank #").append(data.rank)
                    .append(": eligible (≥3 samples, ≥90% replies, verified address). Ordering: median, then jitter, then failure rate.");
        } else {
            sb.append("Not ranked: ");
            if (data.hostCount > 0 && data.verifiedHosts < data.hostCount) {
                sb.append("it did not return an address for every target host.");
            } else if (data.samples.size() < Ranking.MIN_SAMPLES) {
                sb.append("fewer than " + Ranking.MIN_SAMPLES + " successful samples.");
            } else {
                sb.append("failure rate above 10%.");
            }
        }
        sb.append('\n').append(Ranking.explain(data, rankProfile, weightsForProfile()));
        CountryVerdict stored = discoveryStore == null ? null
                : discoveryStore.countries().get(data.resolver.address);
        if (stored != null) {
            long now = System.currentTimeMillis();
            sb.append('\n').append("Country record: ")
                    .append(stored.statusAt(now).name().toLowerCase(Locale.ROOT));
            if (stored.region != null) sb.append(" · region ").append(stored.region);
            sb.append(" · agreement ")
                    .append(stored.consistency.name().toLowerCase(Locale.ROOT))
                    .append(" · confidence ").append(stored.confidence.label()).append('\n');
            sb.append("Sources answered: ")
                    .append(stored.sourcesAnswered.isEmpty() ? "none" : join(stored.sourcesAnswered));
            if (!stored.sourcesConflicting.isEmpty()) {
                sb.append(" · disagreed: ").append(join(stored.sourcesConflicting));
            }
            sb.append('\n').append("Last checked: ")
                    .append(CountryExpiry.staleReason(stored, now));
            if (!stored.lastError.isEmpty()) sb.append("\nLast failure: ").append(stored.lastError);
            sb.append('\n');
        }
        new AlertDialog.Builder(this)
                .setTitle("Resolver detail")
                .setMessage(sb.toString())
                .setNeutralButton("REFRESH COUNTRY", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        openCountryMonitor(Collections.singletonList(data.resolver));
                    }
                })
                .setPositiveButton("CLOSE", null)
                .show();
    }

    private String samplesText(List<Double> values) {
        if (values.isEmpty()) return "none";
        StringBuilder sb = new StringBuilder();
        for (double value : values) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(String.format(Locale.US, "%.1f", value));
        }
        return sb.toString() + " ms";
    }

    private String join(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(value);
        }
        return sb.toString();
    }

    private static String ms(double value) {
        return String.format(Locale.US, "%.1f ms", value);
    }

    private static int failPct(ResultRow row) {
        return (int) Math.round(100.0 - row.successRate * 100.0);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void copy(String label, String text) {
        if (text == null || text.trim().isEmpty()) {
            toast("Nothing to copy");
            return;
        }
        ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager != null) manager.setPrimaryClip(ClipData.newPlainText(label, text));
        toast("Copied");
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onProgress(final int completed, final int total) {
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                updateProgress(completed, total);
            }
        });
    }

    /**
     * One row appears as soon as one unit completes. The repaint is coalesced to at most one
     * pending pass on the main thread, so a burst of finished units cannot flood the message
     * queue and leave the table frozen while the benchmark is running.
     */
    @Override
    public void onUnit(final UnitResult unit) {
        if (!liveRefreshQueued.compareAndSet(false, true)) return;
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                liveRefreshQueued.set(false);
                if (activeTargetKey == null) activeTargetKey = unit.target.key;
                if (unit.target.key.equals(activeTargetKey)) {
                    refreshRows(controller.units(), activeTargetKey);
                }
            }
        });
    }

    @Override
    public void onFinished(final RunSummary result) {
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                summary = result;
                paused = false;
                setRunningUi(false);
                if (activeTargetKey == null || result.target(activeTargetKey) == null) {
                    activeTargetKey = result.targets.isEmpty() ? null : result.targets.get(0).key;
                }
                buildTabs(result.targets);
                refreshResults();
                updateMetrics();
                targetAdapter.setSummary(result);
                ThemeApplier.setStatusDot(statusDot, ui, result.isEmpty() ? "idle" : "ok");
                statusText.setText(result.cancelled ? "cancelled" : "done");
                progressText.setText(result.cancelled ? "cancelled" : result.units.size() + " units");
                aiStatus.setText(result.isEmpty() ? "No measurements returned."
                        : "Last run ready · " + result.units.size() + " units");
                history.add(result, activeTargetKey);
                for (String note : Diagnostics.analyze(result, activeTargetKey)) {
                    LogBus.log("WARN", note);
                }
                for (String note : NetworkAdvisor.warnings(result)) {
                    LogBus.log("WARN", note);
                }
                LogBus.log("INFO", "network path used: " + result.pathLabel
                        + " · timeouts " + result.timeouts() + " · connection failures "
                        + result.connectionFailures() + " · invalid " + result.invalidReplies());
                updateNetworkReportData();
                refreshNetworkState();
                // Country detection belongs to a benchmark, not only to discovery. It starts
                // once the run has finished so no geolocation request can add traffic while
                // latency is being measured; a stopped run detects on its partial rows.
                startCountryDetection(result.resolvers, false, "benchmark finished");
            }
        });
    }

    @Override
    public void onLog(String level, String message) {
        // LogBus already mirrors engine lines into the Log panel sink.
    }

    @Override
    public Object onRetainCustomNonConfigurationInstance() {
        return controller;
    }

    @Override
    protected void onPause() {
        // Anything the monitor staged is persisted before the process can be killed.
        if (discoveryStore != null) discoveryStore.flushCountries();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        LogBus.removeSink(logSink);
        if (discoveryDialog != null && discoveryDialog.isShowing()) discoveryDialog.dismiss();
        controller.detach(this);
        if (isFinishing()) controller.cancel();
        super.onDestroy();
    }
}
