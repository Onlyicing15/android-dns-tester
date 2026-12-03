package com.onlyicing.dnsconsole.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.BenchmarkConfig;
import com.onlyicing.dnsconsole.engine.CountryCatalog;
import com.onlyicing.dnsconsole.engine.CountryDetector;
import com.onlyicing.dnsconsole.engine.HttpGeoSource;
import com.onlyicing.dnsconsole.engine.LogBus;
import com.onlyicing.dnsconsole.engine.CountryDirectory;
import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.DiscoveryPlanner;
import com.onlyicing.dnsconsole.engine.DiscoverySpec;
import com.onlyicing.dnsconsole.engine.DnsProber;
import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.engine.ScanCheckpoint;
import com.onlyicing.dnsconsole.engine.ScanSession;
import com.onlyicing.dnsconsole.engine.TargetService;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * DNS discovery: countries, ranges, exclusions, saved profiles, screening with live
 * results, pause/stop, country detection and a checkpointed scan.
 *
 * <p>Every number shown comes from {@link ScanSession}, which issues real DNS probes and
 * real geolocation lookups. The dialog only decides the plan and displays the outcome.</p>
 */
public final class DiscoveryDialog extends Dialog {

    public interface Listener {
        void onAddResolvers(List<Resolver> resolvers);

        void onCopy(String label, String text);

        void onOutcome(ScanSession.Outcome outcome);
    }

    private static final int MAX_DETECT = 40;

    private final UiSettings.Palette palette;
    private final DiscoveryStore store;
    private final List<Resolver> selection;
    private final TargetService target;
    private final BenchmarkConfig probeConfig;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final DiscoveryAdapter adapter = new DiscoveryAdapter();
    private final Map<String, CountryVerdict> detected = new LinkedHashMap<>();

    private final DiscoverySpec.Builder builder;
    private final Map<String, TextView> countryChips = new LinkedHashMap<>();
    private final TextView[] modeChips = new TextView[DiscoverySpec.Mode.values().length];
    private final TextView[] toggleChips = new TextView[3];

    private EditText rangesInput;
    private EditText exclusionsInput;
    private TextView planText;
    private TextView status;
    private TextView progress;
    private TextView startButton;
    private TextView pauseButton;
    private TextView stopButton;
    private TextView applyButton;
    private TextView csvButton;
    private TextView detectButton;
    private DiscoverySpec.Mode mode;
    private int maxResolvers;
    private int perCountry;
    private int screenSamples;
    private int deepSamples;
    private boolean includeIpv6 = true;
    private boolean detectCountries = true;
    private boolean resumeScan = true;

    private ScanSession session;
    private ScanSession.Outcome lastOutcome;
    private CountryDetector detectDetector;
    private Thread detectThread;
    private volatile boolean detecting;
    private volatile boolean closed;

    public DiscoveryDialog(Context context, UiSettings ui, DiscoveryStore store,
                           List<Resolver> selection, TargetService target,
                           BenchmarkConfig probeConfig, Listener listener) {
        super(context);
        this.palette = ui.palette();
        this.store = store;
        this.selection = new ArrayList<>(selection);
        this.target = target;
        this.probeConfig = probeConfig;
        this.listener = listener;
        DiscoverySpec last = store.last();
        DiscoverySpec base = last == null ? DiscoverySpec.defaults() : last;
        this.builder = DiscoverySpec.builder()
                .mode(base.mode)
                .countries(base.countries)
                .ranges(base.rangesText)
                .exclusions(base.exclusionsText)
                .maxResolvers(base.maxResolvers)
                .perCountry(base.perCountry)
                .rangeCandidates(base.rangeCandidates)
                .screenSamples(base.screenSamples)
                .deepSamples(base.deepSamples)
                .includeIpv6(base.includeIpv6)
                .detectCountries(base.detectCountries)
                .resume(base.resume)
                .seed(base.seed);
        this.mode = base.mode;
        this.maxResolvers = base.maxResolvers;
        this.perCountry = base.perCountry;
        this.screenSamples = base.screenSamples;
        this.deepSamples = base.deepSamples;
        this.includeIpv6 = base.includeIpv6;
        this.detectCountries = base.detectCountries;
        this.resumeScan = base.resume;
        setTitle("DNS discovery");
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildContent());
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(palette.bg));
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getContext().getResources().getDisplayMetrics().widthPixels * 0.97f);
            params.height = (int) (getContext().getResources().getDisplayMetrics().heightPixels * 0.94f);
            window.setAttributes(params);
        }
        updatePlan();
    }

    /** The plan the dialog currently describes; used by tests and by the preview line. */
    public DiscoverySpec currentSpec() {
        return buildSpec();
    }

    public String planPreview() {
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(buildSpec(), store.countries());
        return plan.candidates.size() + " candidates" + (plan.excluded > 0
                ? " · " + plan.excluded + " excluded" : "")
                + (plan.duplicates > 0 ? " · " + plan.duplicates + " duplicates" : "");
    }

    private DiscoverySpec buildSpec() {
        return builder.mode(mode)
                .maxResolvers(maxResolvers)
                .perCountry(perCountry)
                .screenSamples(screenSamples)
                .deepSamples(deepSamples)
                .includeIpv6(includeIpv6)
                .detectCountries(detectCountries)
                .resume(resumeScan)
                .ranges(rangesInput == null ? "" : rangesInput.getText().toString())
                .exclusions(exclusionsInput == null ? "" : exclusionsInput.getText().toString())
                .manual(selection)
                .build();
    }

    // ---------------------------------------------------------------- content

    private View buildContent() {
        LinearLayout root = Widgets.column(getContext());
        root.setBackgroundColor(palette.bg);
        int pad = Widgets.dp(getContext(), 10);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout header = Widgets.row(getContext());
        header.addView(Widgets.heading(getContext(), "DNS DISCOVERY", palette.text));
        status = Widgets.text(getContext(), "", 9f, palette.textFaint);
        status.setPadding(Widgets.dp(getContext(), 8), 0, 0, 0);
        header.addView(status);
        header.addView(new View(getContext()), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView close = Widgets.action(getContext(), "CLOSE", palette.textDim);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        header.addView(close);
        root.addView(header);

        planText = Widgets.text(getContext(), "", 9f, palette.textDim);
        planText.setPadding(0, Widgets.dp(getContext(), 4), 0, 0);
        root.addView(planText);

        LinearLayout modes = Widgets.row(getContext());
        DiscoverySpec.Mode[] values = DiscoverySpec.Mode.values();
        for (int i = 0; i < values.length; i++) {
            final DiscoverySpec.Mode mode = values[i];
            final TextView chip = Widgets.chip(getContext(), mode.label(), false, palette.accent,
                    palette.textDim);
            chip.setTag(mode.name());
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    DiscoveryDialog.this.mode = mode;
                    updateModeChips();
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(getContext(), 4);
            modes.addView(chip, params);
            modeChips[i] = chip;
        }
        root.addView(scroll(modes));
        updateModeChips();

        root.addView(label("COUNTRIES · tap to include, none means all"));
        LinearLayout countries = Widgets.row(getContext());
        TextView all = Widgets.chip(getContext(), "ALL", true, palette.accent, palette.textDim);
        all.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                builder.countries(new LinkedHashSet<String>());
                updateCountryChips();
                updatePlan();
            }
        });
        countries.addView(all);
        for (final String group : CountryCatalog.groups()) {
            int seeds = CountryCatalog.seedsIn(group);
            final String code = group;
            TextView chip = Widgets.chip(getContext(), group + " " + seeds, false, palette.accent,
                    palette.textDim);
            chip.setTag("country:" + group);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    builder.toggleCountry(code);
                    updateCountryChips();
                    updatePlan();
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(getContext(), 4);
            countries.addView(chip, params);
            countryChips.put(group, chip);
        }
        root.addView(scroll(countries));
        updateCountryChips();

        rangesInput = Widgets.field(getContext(), "IPv4/IPv6 CIDR or start-end, one per line",
                palette.text, palette.textFaint);
        rangesInput.setSingleLine(false);
        rangesInput.setMinLines(2);
        rangesInput.setMaxLines(3);
        rangesInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        rangesInput.setText(builder.build().rangesText);
        rangesInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updatePlan();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        LinearLayout.LayoutParams rangeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rangeParams.topMargin = Widgets.dp(getContext(), 6);
        root.addView(rangesInput, rangeParams);

        exclusionsInput = Widgets.field(getContext(), "exclusions: IPs, CIDRs or country:XX",
                palette.text, palette.textFaint);
        exclusionsInput.setText(builder.build().exclusionsText);
        exclusionsInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updatePlan();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        root.addView(exclusionsInput);

        LinearLayout limits = Widgets.row(getContext());
        limits.addView(stepper("MAX", new Stepper() {
            @Override
            public int value() {
                return maxResolvers;
            }

            @Override
            public void set(int value) {
                maxResolvers = Math.max(1, Math.min(2000, value));
            }
        }, 20));
        limits.addView(stepper("/CTRY", new Stepper() {
            @Override
            public int value() {
                return perCountry;
            }

            @Override
            public void set(int value) {
                perCountry = Math.max(1, Math.min(500, value));
            }
        }, 2));
        limits.addView(stepper("SCREEN", new Stepper() {
            @Override
            public int value() {
                return screenSamples;
            }

            @Override
            public void set(int value) {
                screenSamples = Math.max(1, Math.min(5, value));
            }
        }, 1));
        limits.addView(stepper("DEEP", new Stepper() {
            @Override
            public int value() {
                return deepSamples;
            }

            @Override
            public void set(int value) {
                deepSamples = Math.max(3, Math.min(30, value));
            }
        }, 1));
        root.addView(limits);

        LinearLayout toggles = Widgets.row(getContext());
        String[] labels = {"IPv6", "DETECT COUNTRIES", "RESUME"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            final TextView chip = Widgets.chip(getContext(), labels[i], false, palette.accent,
                    palette.textDim);
            chip.setTag("toggle:" + labels[i]);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (index == 0) includeIpv6 = !includeIpv6;
                    else if (index == 1) detectCountries = !detectCountries;
                    else resumeScan = !resumeScan;
                    updateToggleChips();
                    updatePlan();
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(getContext(), 4);
            toggles.addView(chip, params);
            toggleChips[i] = chip;
        }
        root.addView(scroll(toggles));
        updateToggleChips();

        LinearLayout actions = Widgets.row(getContext());
        startButton = Widgets.action(getContext(), "START SCAN", palette.onAccent);
        startButton.setTag("start");
        startButton.setBackgroundResource(R.drawable.bg_button_primary);
        startButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmAndStart();
            }
        });
        actions.addView(startButton);
        pauseButton = Widgets.action(getContext(), "PAUSE", palette.textDim);
        pauseButton.setTag("pause");
        pauseButton.setEnabled(false);
        pauseButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePause();
            }
        });
        actions.addView(pauseButton);
        stopButton = Widgets.action(getContext(), "STOP", palette.textDim);
        stopButton.setTag("stop");
        stopButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stop();
            }
        });
        actions.addView(stopButton);
        detectButton = Widgets.action(getContext(), "DETECT COUNTRIES", palette.textDim);
        detectButton.setTag("detect");
        detectButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                detectCountriesOnly();
            }
        });
        actions.addView(detectButton);
        applyButton = Widgets.action(getContext(), "ADD TO APP", palette.textDim);
        applyButton.setTag("apply");
        applyButton.setEnabled(false);
        applyButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyDiscovered();
            }
        });
        actions.addView(applyButton);
        csvButton = Widgets.action(getContext(), "CSV", palette.textDim);
        csvButton.setTag("csv");
        csvButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (lastOutcome != null) listener.onCopy("Discovery CSV", lastOutcome.csv());
                else status.setText("nothing measured yet");
            }
        });
        actions.addView(csvButton);
        TextView save = Widgets.action(getContext(), "SAVE", palette.textDim);
        save.setTag("save");
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveProfile();
            }
        });
        actions.addView(save);
        TextView load = Widgets.action(getContext(), "LOAD", palette.textDim);
        load.setTag("load");
        load.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadProfile();
            }
        });
        actions.addView(load);
        root.addView(scroll(actions));

        progress = Widgets.text(getContext(), target == null ? "no target"
                : "target " + target.name + " · " + target.primaryHost(), 8.5f, palette.textFaint);
        progress.setPadding(0, Widgets.dp(getContext(), 3), 0, Widgets.dp(getContext(), 3));
        root.addView(progress);

        RecyclerView list = new RecyclerView(getContext());
        list.setLayoutManager(new LinearLayoutManager(getContext()));
        list.setAdapter(adapter);
        list.setItemAnimator(null);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listParams.topMargin = Widgets.dp(getContext(), 2);
        root.addView(list, listParams);

        LinearLayout footer = Widgets.row(getContext());
        TextView note = Widgets.text(getContext(), "Screening sends a few DNS queries per "
                + "candidate; countries come from 3 repeats across independent sources. "
                + "Real measurements only.", 7.5f, palette.textFaint);
        note.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        footer.addView(note);
        root.addView(footer);
        return root;
    }

    private HorizontalScrollView scroll(View content) {
        HorizontalScrollView view = new HorizontalScrollView(getContext());
        view.setHorizontalScrollBarEnabled(false);
        view.addView(content);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Widgets.dp(getContext(), 3);
        view.setLayoutParams(params);
        return view;
    }

    private TextView label(String text) {
        TextView view = Widgets.text(getContext(), text, 7.5f, palette.textFaint);
        view.setLetterSpacing(0.08f);
        view.setPadding(0, Widgets.dp(getContext(), 4), 0, 0);
        return view;
    }

    private interface Stepper {
        int value();

        void set(int value);
    }

    private View stepper(String name, final Stepper stepper, final int step) {
        LinearLayout group = Widgets.column(getContext());
        TextView caption = Widgets.text(getContext(), name, 7f, palette.textFaint);
        group.addView(caption);
        LinearLayout controls = Widgets.row(getContext());
        TextView minus = Widgets.action(getContext(), "−", palette.textDim);
        minus.setTag("minus:" + name);
        minus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepper.set(stepper.value() - step);
                updateSteppers();
                updatePlan();
            }
        });
        controls.addView(minus);
        final TextView value = Widgets.text(getContext(), "", 10f, palette.text);
        value.setTag("value:" + name);
        value.setGravity(android.view.Gravity.CENTER);
        value.setMinWidth(Widgets.dp(getContext(), 34));
        controls.addView(value);
        TextView plus = Widgets.action(getContext(), "+", palette.textDim);
        plus.setTag("plus:" + name);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepper.set(stepper.value() + step);
                updateSteppers();
                updatePlan();
            }
        });
        controls.addView(plus);
        group.addView(controls);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = Widgets.dp(getContext(), 6);
        group.setLayoutParams(params);
        stepperValues.add(value);
        return group;
    }

    private final List<TextView> stepperValues = new ArrayList<>();

    private void updateSteppers() {
        if (stepperValues.size() != 4) return;
        stepperValues.get(0).setText(String.valueOf(maxResolvers));
        stepperValues.get(1).setText(String.valueOf(perCountry));
        stepperValues.get(2).setText(String.valueOf(screenSamples));
        stepperValues.get(3).setText(String.valueOf(deepSamples));
    }

    private void updateModeChips() {
        for (int i = 0; i < modeChips.length; i++) {
            boolean on = DiscoverySpec.Mode.values()[i] == mode;
            modeChips[i].setBackgroundResource(on ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
            modeChips[i].setTextColor(on ? palette.accent : palette.textDim);
        }
        updatePlan();
    }

    private void updateCountryChips() {
        Set<String> chosen = builder.build().countries;
        for (Map.Entry<String, TextView> entry : countryChips.entrySet()) {
            boolean on = chosen.contains(entry.getKey());
            entry.getValue().setBackgroundResource(on ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
            entry.getValue().setTextColor(on ? palette.accent : palette.textDim);
        }
    }

    private void updateToggleChips() {
        boolean[] values = {includeIpv6, detectCountries, resumeScan};
        for (int i = 0; i < toggleChips.length; i++) {
            toggleChips[i].setBackgroundResource(values[i] ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
            toggleChips[i].setTextColor(values[i] ? palette.accent : palette.textDim);
        }
    }

    private void updatePlan() {
        updateSteppers();
        if (planText == null) return;
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(buildSpec(), store.countries());
        StringBuilder sb = new StringBuilder(planPreview());
        sb.append(" · ").append(buildSpec().mode.label());
        if (!plan.invalidRanges.isEmpty()) {
            sb.append(" · ").append(plan.invalidRanges.size()).append(" bad range line(s)");
        }
        planText.setText(sb.toString());
        status.setText(plan.candidates.isEmpty() ? "nothing to scan" : "");
    }

    // --------------------------------------------------------------- scanning

    private void confirmAndStart() {
        if (session != null && session.isRunning()) {
            status.setText("a scan is already running");
            return;
        }
        final DiscoverySpec spec = buildSpec();
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(spec, store.countries());
        if (plan.candidates.isEmpty()) {
            status.setText("add a range or choose a country first");
            return;
        }
        long probes = (long) plan.candidates.size() * (spec.screenSamples + 1);
        new AlertDialog.Builder(getContext())
                .setTitle("Start discovery scan")
                .setMessage(plan.candidates.size() + " candidates against " + (target == null
                        ? "no target" : target.primaryHost()) + ".\n\n"
                        + "Screening sends up to " + probes + " small DNS queries (a few KB each), "
                        + "then deep-tests the resolvers that answered with " + spec.deepSamples
                        + " samples. Country detection adds 3 repeats per resolver against "
                        + "public geolocation sources. Nothing is scanned until you confirm.")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("START", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        startScan(spec);
                    }
                })
                .show();
    }

    private void startScan(DiscoverySpec spec) {
        if (target == null || target.hosts.isEmpty()) {
            status.setText("choose a target service first");
            return;
        }
        adapter.setRows(new ArrayList<ScanSession.ScreeningRow>());
        lastOutcome = null;
        applyButton.setEnabled(false);
        DnsProber prober = new DnsProber();
        File file = new File(getContext().getFilesDir(), "discovery-checkpoint.json");
        session = ScanSession.defaults(prober, store.countries(),
                new ScanCheckpoint.FileCheckpoint(file));
        status.setText("running · " + spec.mode.label());
        startButton.setEnabled(false);
        pauseButton.setEnabled(true);
        pauseButton.setText("PAUSE");
        stopButton.setEnabled(true);
        probeConfigLabel();
        session.start(spec, target, probeConfig, new ScanSession.Listener() {
            @Override
            public void onLog(String level, String message) {
                // Discovery events belong in the Log panel as well: without this the scan
                // looked silent even when country detection was running.
                if (message != null && !message.isEmpty()) LogBus.log(level, "discovery · " + message);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (message != null && !message.isEmpty()) progress.setText(message);
                    }
                });
            }

            @Override
            public void onProgress(final ScanSession.Progress value) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (closed) return;
                        progress.setText(value.label()
                                + (value.etaMs > 0 ? " · ~" + Math.max(1, value.etaMs / 1000) + "s" : "")
                                + (value.paused ? " · paused" : ""));
                        pauseButton.setText(value.paused ? "RESUME" : "PAUSE");
                    }
                });
            }

            @Override
            public void onRow(final ScanSession.ScreeningRow row) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (closed) return;
                        adapter.update(row);
                    }
                });
            }

            @Override
            public void onCountry(final Resolver resolver, final CountryVerdict verdict) {
                store.record(verdict);
                synchronized (detected) {
                    detected.put(resolver.key(), verdict);
                }
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (closed) return;
                        status.setText("country " + resolver.address + " → " + verdict.label());
                    }
                });
            }

            @Override
            public void onFinished(final ScanSession.Outcome outcome) {
                store.saveCountries();
                store.saveLast(outcome.spec);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (closed) return;
                        lastOutcome = outcome;
                        session = null;
                        startButton.setEnabled(true);
                        pauseButton.setEnabled(false);
                        stopButton.setEnabled(false);
                        applyButton.setEnabled(!outcome.discovered.isEmpty());
                        status.setText(outcome.summary());
                        progress.setText(outcome.cancelled ? "stopped · partial results kept"
                                : "finished · " + outcome.ranked.size() + " ranked");
                        adapter.setRows(outcome.rows);
                        listener.onOutcome(outcome);
                    }
                });
            }
        });
    }

    private void probeConfigLabel() {
        if (probeConfig == null) return;
        progress.setText("target " + target.name + " · " + probeConfig.transportLabel()
                + " · " + probeConfig.timeoutMs + " ms timeout · " + probeConfig.workers + " workers");
    }

    private void togglePause() {
        if (session == null) return;
        if (session.control().isPaused()) {
            session.resume();
            pauseButton.setText("PAUSE");
            status.setText("resumed");
        } else {
            session.pause();
            pauseButton.setText("RESUME");
            status.setText("paused · no new probes are sent");
        }
    }

    private void stop() {
        if (session != null) {
            session.cancel();
            status.setText("stopping…");
        }
        detecting = false;
        if (detectDetector != null) detectDetector.cancel();
        Thread thread = detectThread;
        if (thread != null) thread.interrupt();
    }

    /**
     * Country-only detection: no benchmark, no DNS load. Three repeats per resolver across
     * the independent sources, recorded with their consistency and confidence.
     */
    private void detectCountriesOnly() {
        if (detecting) {
            status.setText("country detection already running");
            return;
        }
        DiscoveryPlanner.Plan plan = DiscoveryPlanner.plan(buildSpec(), store.countries());
        final List<Resolver> candidates = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (DiscoveryPlanner.Candidate candidate : plan.candidates) {
            if (candidates.size() >= MAX_DETECT) break;
            if (seen.add(candidate.resolver.key())) candidates.add(candidate.resolver);
        }
        if (candidates.isEmpty()) {
            status.setText("add a range, choose a country or import a list first");
            return;
        }
        detecting = true;
        detectButton.setEnabled(false);
        status.setText("detecting countries for " + candidates.size() + " resolvers…");
        LogBus.log("INFO", "country detection requested · discovery dialog · "
                + candidates.size() + " resolvers · " + CountryDetector.DEFAULT_REPEATS
                + " repeats × " + HttpGeoSource.defaults().size() + " sources");
        detectThread = new Thread(new Runnable() {
            @Override
            public void run() {
                CountryDetector detector = new CountryDetector();
                detectDetector = detector;
                detector.reset();
                int done = 0;
                int known = 0;
                for (final Resolver resolver : candidates) {
                    if (!detecting || closed || detector.isCancelled()) break;
                    final CountryVerdict verdict;
                    try {
                        verdict = detector.detect(resolver);
                    } catch (RuntimeException e) {
                        LogBus.log("ERROR", "country detection failed for " + resolver.address
                                + ": " + e);
                        continue;
                    }
                    store.record(verdict);
                    com.onlyicing.dnsconsole.engine.CountryDirectory.applyTo(resolver, verdict,
                            System.currentTimeMillis());
                    done++;
                    if (verdict.known()) known++;
                    final int current = done;
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (closed) return;
                            adapter.update(rowFor(resolver, verdict));
                            status.setText("detected " + current + "/" + candidates.size()
                                    + " · " + resolver.address + " → " + verdict.label()
                                    + " (" + verdict.outcome() + ")");
                        }
                    });
                }
                detectDetector = null;
                final int finishedKnown = known;
                final int finishedDone = done;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (closed) return;
                        detecting = false;
                        detectButton.setEnabled(true);
                        status.setText("country detection finished · " + finishedKnown + "/"
                                + finishedDone + " detected · "
                                + store.countries().size() + " verdicts stored");
                    }
                });
            }
        }, "dns-detect-countries");
        detectThread.setDaemon(true);
        detectThread.start();
    }

    private ScanSession.ScreeningRow rowFor(Resolver resolver, CountryVerdict verdict) {
        return ScanSession.countryOnly(resolver, verdict);
    }

    private void applyDiscovered() {
        if (lastOutcome == null || lastOutcome.discovered.isEmpty()) {
            status.setText("no answered resolvers to add yet");
            return;
        }
        List<Resolver> added = new ArrayList<>();
        for (Resolver resolver : lastOutcome.discovered) {
            CountryVerdict verdict = store.countries().get(resolver.address);
            if (verdict != null) {
                com.onlyicing.dnsconsole.engine.CountryDirectory.applyTo(resolver, verdict,
                        System.currentTimeMillis());
            }
            added.add(resolver);
        }
        listener.onAddResolvers(added);
        status.setText(added.size() + " resolvers added with their detected countries");
    }

    // ---------------------------------------------------------------- profiles

    private void saveProfile() {
        final EditText name = Widgets.field(getContext(), "profile name", palette.text,
                palette.textFaint);
        new AlertDialog.Builder(getContext())
                .setTitle("Save discovery profile")
                .setView(name)
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("SAVE", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        boolean ok = store.saveProfile(name.getText().toString(), buildSpec());
                        status.setText(ok ? "profile saved" : "profile name required");
                    }
                })
                .show();
    }

    private void loadProfile() {
        final List<String> names = store.profileNames();
        if (names.isEmpty()) {
            status.setText("no saved profiles yet");
            return;
        }
        new AlertDialog.Builder(getContext())
                .setTitle("Load discovery profile")
                .setItems(names.toArray(new CharSequence[0]),
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which) {
                                applySpec(store.profiles().get(names.get(which)));
                            }
                        })
                .show();
    }

    private void applySpec(DiscoverySpec spec) {
        if (spec == null) return;
        mode = spec.mode;
        builder.mode(spec.mode).countries(spec.countries)
                .maxResolvers(spec.maxResolvers).perCountry(spec.perCountry)
                .screenSamples(spec.screenSamples).deepSamples(spec.deepSamples)
                .includeIpv6(spec.includeIpv6).detectCountries(spec.detectCountries)
                .resume(spec.resume).seed(spec.seed);
        maxResolvers = spec.maxResolvers;
        perCountry = spec.perCountry;
        screenSamples = spec.screenSamples;
        deepSamples = spec.deepSamples;
        includeIpv6 = spec.includeIpv6;
        detectCountries = spec.detectCountries;
        resumeScan = spec.resume;
        if (rangesInput != null) rangesInput.setText(spec.rangesText);
        if (exclusionsInput != null) exclusionsInput.setText(spec.exclusionsText);
        updateModeChips();
        updateCountryChips();
        updateToggleChips();
        updatePlan();
        status.setText("profile loaded");
    }

    @Override
    public void dismiss() {
        closed = true;
        detecting = false;
        if (session != null) {
            session.cancel();
            session = null;
        }
        Thread thread = detectThread;
        if (thread != null) thread.interrupt();
        super.dismiss();
    }

    private static String fmt(double value) {
        return String.format(Locale.US, "%.1f", value);
    }
}
