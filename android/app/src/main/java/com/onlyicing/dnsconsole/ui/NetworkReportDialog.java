package com.onlyicing.dnsconsole.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.BufferbloatAnalyzer;
import com.onlyicing.dnsconsole.engine.ComparisonReport;
import com.onlyicing.dnsconsole.engine.MtuDiagnostics;
import com.onlyicing.dnsconsole.engine.NetworkAdvisor;
import com.onlyicing.dnsconsole.engine.NetworkFacts;
import com.onlyicing.dnsconsole.engine.NetworkPath;
import com.onlyicing.dnsconsole.engine.ResultRow;
import com.onlyicing.dnsconsole.engine.RunSummary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Network intelligence: what the device's networks are, which path each run really used,
 * the MTU evidence, and the VPN vs Direct comparison. Everything shown is read from the
 * platform or measured; a missing value is shown as Unknown with its reason.
 */
public final class NetworkReportDialog extends Dialog {

    public interface Listener {
        default void onMeasureMtu(NetworkPath path) {
        }

        default void onRunCompare() {
        }

        default void onRunBufferbloat() {
        }

        default void onCopy(String label, String text) {
        }
    }

    private final UiSettings settings;
    private final Listener listener;
    private final Context ctx;
    private ScrollView scroller;
    private LinearLayout content;

    private NetworkFacts facts = NetworkFacts.unavailable("not scanned yet");
    private ComparisonReport comparison;
    private MtuDiagnostics.Result vpnMtu;
    private MtuDiagnostics.Result directMtu;
    private String vpnState = "";
    private String directState = "";
    private final List<RunSummary> runs = new ArrayList<>();
    private String networkSummary = "";
    private BufferbloatAnalyzer.Result lastBloat;
    private final List<HistoryStore.BloatEntry> bloatHistory = new ArrayList<>();

    public NetworkReportDialog(Context context, UiSettings settings, Listener listener) {
        super(context);
        this.settings = settings;
        this.listener = listener == null ? new Listener() {
        } : listener;
        this.ctx = context;
        setTitle("Network diagnostics");
    }

    public void update(NetworkFacts facts, ComparisonReport comparison, MtuDiagnostics.Result vpnMtu,
                       MtuDiagnostics.Result directMtu, String vpnState, String directState,
                       List<RunSummary> runs, String networkSummary) {
        this.facts = facts == null ? NetworkFacts.unavailable("not scanned") : facts;
        this.comparison = comparison;
        this.vpnMtu = vpnMtu;
        this.directMtu = directMtu;
        this.vpnState = vpnState == null ? "" : vpnState;
        this.directState = directState == null ? "" : directState;
        this.runs.clear();
        if (runs != null) this.runs.addAll(runs);
        this.networkSummary = networkSummary == null ? "" : networkSummary;
        if (isShowing()) rebuild();
    }

    /** Loaded-latency result and its history, shown next to the DNS/TCP comparison. */
    public void setBufferbloat(BufferbloatAnalyzer.Result last,
                              List<HistoryStore.BloatEntry> history) {
        this.lastBloat = last;
        bloatHistory.clear();
        if (history != null) bloatHistory.addAll(history);
        if (isShowing()) rebuild();
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        scroller = new ScrollView(getContext());
        scroller.setId(R.id.settings_root);
        content = Widgets.column(getContext());
        content.setPadding(Widgets.dp(ctx, 12), Widgets.dp(ctx, 10),
                Widgets.dp(ctx, 12), Widgets.dp(ctx, 16));
        scroller.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroller);
        rebuild();
        Window window = getWindow();
        if (window != null) {
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getContext().getResources().getDisplayMetrics().widthPixels * 0.96f);
            params.height = (int) (getContext().getResources().getDisplayMetrics().heightPixels * 0.9f);
            window.setAttributes(params);
            Anim.windowEnter(window, settings.animationDuration());
        }
    }

    private void rebuild() {
        if (content == null) return;
        final int scrollY = scroller == null ? 0 : scroller.getScrollY();
        UiSettings.Palette p = settings.palette();
        content.removeAllViews();
        content.setBackgroundColor(p.bg);
        content.addView(header(p));
        content.addView(section("Diagnostics", p));
        for (NetworkAdvisor.Finding finding : findings()) {
            content.addView(finding(finding, p));
        }
        content.addView(section("Networks", p));
        content.addView(networkTable(p));
        content.addView(section("Paths this run used", p));
        content.addView(pathRow("VPN", vpnState, vpnMtu, p));
        content.addView(pathRow("DIRECT", directState, directMtu, p));
        content.addView(section("MTU diagnostics", p));
        content.addView(mtuBlock("VPN", vpnMtu, NetworkPath.VPN, p));
        content.addView(mtuBlock("DIRECT", directMtu, NetworkPath.DIRECT, p));
        content.addView(Widgets.text(getContext(), MtuDiagnostics.overheadNote(vpnMtu, directMtu),
                9f, p.textDim));
        content.addView(section("Loaded latency (bufferbloat)", p));
        content.addView(bufferbloatBlock(p));
        content.addView(section("VPN vs Direct", p));
        content.addView(comparisonBlock(p));
        content.addView(section("Resolver ranking per path", p));
        content.addView(rankingBlock(p));
        content.addView(exportRow(p));
        ThemeApplier.applyAppearance(content, settings);
        Window window = getWindow();
        if (window != null) window.setBackgroundDrawable(new ColorDrawable(p.bg));
        if (scroller != null) {
            scroller.post(new Runnable() {
                @Override
                public void run() {
                    scroller.scrollTo(0, scrollY);
                }
            });
        }
    }

    private List<NetworkAdvisor.Finding> findings() {
        return NetworkAdvisor.analyze(facts, comparison, vpnMtu, directMtu, vpnState, directState);
    }

    private View header(UiSettings.Palette p) {
        LinearLayout column = Widgets.column(getContext());
        TextView title = Widgets.text(getContext(), "NETWORK INTELLIGENCE", 11f, p.text);
        title.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        column.addView(title);
        column.addView(Widgets.text(getContext(), facts.summary(), 9f, p.textDim));
        if (!networkSummary.isEmpty()) {
            column.addView(Widgets.text(getContext(), networkSummary, 8.5f, p.textFaint));
        }
        column.setPadding(0, 0, 0, Widgets.dp(ctx, 4));
        return column;
    }

    private View section(String title, UiSettings.Palette p) {
        TextView header = Widgets.text(getContext(), title.toUpperCase(Locale.ROOT), 8.5f, p.textFaint);
        header.setLetterSpacing(0.12f);
        header.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        header.setPadding(0, Widgets.dp(ctx, 12), 0, Widgets.dp(ctx, 3));
        return header;
    }

    private View finding(NetworkAdvisor.Finding finding, UiSettings.Palette p) {
        int color = "WARN".equals(finding.severity) ? p.warn
                : "OK".equals(finding.severity) ? p.ok : p.textDim;
        LinearLayout row = Widgets.row(getContext());
        row.setPadding(0, Widgets.dp(ctx, 2), 0, Widgets.dp(ctx, 2));
        View icon = new View(getContext());
        icon.setBackground(new IconDrawable(IconDrawable.styleOf(settings.iconStyle()), color));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                Widgets.dp(ctx, 8), Widgets.dp(ctx, 8));
        iconParams.rightMargin = Widgets.dp(ctx, 6);
        iconParams.topMargin = Widgets.dp(ctx, 4);
        row.addView(icon, iconParams);
        row.addView(Widgets.text(getContext(), finding.line(), 9.5f, color),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private View networkTable(UiSettings.Palette p) {
        LinearLayout column = Widgets.column(getContext());
        if (!facts.available) {
            column.addView(Widgets.text(getContext(), "Unavailable — " + facts.reason, 9.5f, p.warn));
            return column;
        }
        if (facts.paths.isEmpty()) {
            column.addView(Widgets.text(getContext(), "The platform reported no networks.", 9.5f, p.warn));
            return column;
        }
        for (NetworkFacts.PathInfo info : facts.paths) {
            LinearLayout row = Widgets.row(getContext());
            row.setPadding(0, Widgets.dp(ctx, 2), 0, Widgets.dp(ctx, 2));
            TextView name = Widgets.text(getContext(), (info.active ? "● " : "") + info.label,
                    9.5f, info.vpn ? p.accent : p.text);
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(Widgets.text(getContext(), info.mtuText()
                            + (info.validated ? " · validated" : " · unvalidated"),
                    8.5f, p.textFaint));
            column.addView(row);
        }
        return column;
    }

    private View pathRow(String name, String state, MtuDiagnostics.Result mtu, UiSettings.Palette p) {
        LinearLayout column = Widgets.column(getContext());
        column.setPadding(0, Widgets.dp(ctx, 2), 0, Widgets.dp(ctx, 3));
        TextView title = Widgets.text(getContext(), name + " · " + (state.isEmpty() ? "not run yet" : state),
                9.5f, state.isEmpty() ? p.textFaint : p.text);
        column.addView(title);
        if (mtu != null) {
            column.addView(Widgets.text(getContext(), "MTU " + mtu.localText() + " local · "
                    + mtu.pathText() + " path", 8.5f, p.textFaint));
        }
        return column;
    }

    private View mtuBlock(String name, MtuDiagnostics.Result result, NetworkPath path,
                          UiSettings.Palette p) {
        LinearLayout column = Widgets.column(getContext());
        column.setPadding(0, Widgets.dp(ctx, 2), 0, Widgets.dp(ctx, 6));
        if (result == null) {
            column.addView(Widgets.text(getContext(), name + ": not measured yet", 9.5f, p.textFaint));
        } else {
            column.addView(Widgets.text(getContext(), name + " · effective "
                    + (result.effectiveMtu() > 0 ? result.effectiveMtu() + " bytes" : "Unknown")
                    + " · " + result.confidenceText(), 9.5f, p.text));
            column.addView(Widgets.text(getContext(), "Local: " + result.localText()
                    + (result.localSource.isEmpty() ? "" : " (" + result.localSource + ")")
                    + " · Path: " + result.pathText(), 8.5f, p.textDim));
            column.addView(Widgets.text(getContext(), result.method, 8.5f, p.textFaint));
            column.addView(Widgets.text(getContext(), result.note, 8.5f, p.textFaint));
            StringBuilder probes = new StringBuilder();
            for (com.onlyicing.dnsconsole.engine.DnsProber.SizeProbe probe : result.probes) {
                if (probes.length() > 0) probes.append(" · ");
                probes.append(probe.bytes).append(" ").append(probe.replied ? "ok" : probe.detail);
            }
            if (probes.length() > 0) {
                column.addView(Widgets.text(getContext(), "Probes: " + probes, 8f, p.textFaint));
            }
        }
        TextView measure = Widgets.action(getContext(), "MEASURE " + name + " MTU", p.text);
        measure.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onMeasureMtu(path);
            }
        });
        column.addView(measure);
        return column;
    }

    private View bufferbloatBlock(UiSettings.Palette p) {
        LinearLayout column = Widgets.column(getContext());
        if (lastBloat == null) {
            column.addView(Widgets.text(getContext(), "No loaded-latency run yet. The test"
                    + " generates real download/upload traffic for a few seconds and measures"
                    + " the latency increase.", 9f, p.textDim));
        } else {
            column.addView(Widgets.text(getContext(), lastBloat.summaryLine(), 9.5f,
                    lastBloat.hasMeasurement() ? p.text : p.warn));
            column.addView(Widgets.text(getContext(), "Grades " + lastBloat.grade()
                    + " · primary: " + lastBloat.primaryText(), 8.5f, p.textDim));
            column.addView(Widgets.text(getContext(), "Confidence: "
                    + lastBloat.confidenceText(), 8f, p.textFaint));
        }
        HistoryStore.BloatEntry vpn = latestFor("VPN");
        HistoryStore.BloatEntry direct = latestFor("DIRECT");
        if (vpn != null && direct != null) {
            column.addView(Widgets.text(getContext(), "VPN vs Direct loaded latency: "
                    + "VPN +" + fmt(vpn.increase(vpn.download)) + "/+"
                    + fmt(vpn.increase(vpn.upload)) + " ms vs Direct +"
                    + fmt(direct.increase(direct.download)) + "/+"
                    + fmt(direct.increase(direct.upload)) + " ms (down/up) — "
                    + (vpn.increase(vpn.download) > direct.increase(direct.download) + 15
                    ? "the VPN adds queueing" : "no clear loaded-latency penalty from the VPN"),
                    8.5f, p.text));
        }
        if (!bloatHistory.isEmpty()) {
            column.addView(Widgets.text(getContext(), "History (path · added down / up)",
                    8.5f, p.textFaint));
            for (int i = 0; i < Math.min(4, bloatHistory.size()); i++) {
                HistoryStore.BloatEntry entry = bloatHistory.get(i);
                column.addView(Widgets.text(getContext(), "  " + entry.when() + " · "
                        + (entry.path.isEmpty() ? "default" : entry.path) + " · +"
                        + fmt(entry.increase(entry.download)) + " / +"
                        + fmt(entry.increase(entry.upload)) + " ms", 8.5f, p.textDim));
            }
        }
        TextView run = Widgets.action(getContext(), "BUFFERBLOAT TEST", p.onAccent);
        run.setBackgroundResource(R.drawable.bg_button_primary);
        run.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onRunBufferbloat();
            }
        });
        column.addView(run);
        return column;
    }

    /** Latest loaded-latency run recorded on a path prefix (VPN / DIRECT). */
    private HistoryStore.BloatEntry latestFor(String pathPrefix) {
        for (HistoryStore.BloatEntry entry : bloatHistory) {
            if (entry.path != null && entry.path.toUpperCase(Locale.ROOT)
                    .startsWith(pathPrefix)) return entry;
        }
        return null;
    }

    private View comparisonBlock(UiSettings.Palette p) {
        LinearLayout column = Widgets.column(getContext());
        column.addView(Widgets.text(getContext(), comparison == null
                ? "Run a COMPARE test to measure both paths."
                : comparison.headline(), 9.5f, p.text));
        if (comparison == null) {
            TextView run = Widgets.action(getContext(), "RUN VPN/DIRECT COMPARE", p.onAccent);
            run.setBackgroundResource(R.drawable.bg_button_primary);
            run.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    listener.onRunCompare();
                }
            });
            column.addView(run);
            return column;
        }
        for (String note : comparison.findings()) {
            column.addView(Widgets.text(getContext(), "• " + note, 8.5f, p.textFaint));
        }
        LinearLayout header = Widgets.row(getContext());
        header.setPadding(0, Widgets.dp(ctx, 8), 0, Widgets.dp(ctx, 2));
        header.addView(cell("RESOLVER", 0.42f, p.textFaint, true));
        header.addView(cell("VPN", 0.19f, p.textFaint, true));
        header.addView(cell("DIRECT", 0.19f, p.textFaint, true));
        header.addView(cell("Δ", 0.2f, p.textFaint, true));
        column.addView(header);
        for (ComparisonReport.Delta delta : comparison.deltas) {
            LinearLayout row = Widgets.row(getContext());
            row.setPadding(0, Widgets.dp(ctx, 1), 0, Widgets.dp(ctx, 1));
            row.addView(cell(delta.resolver + " · " + delta.address, 0.42f, p.text, false));
            row.addView(cell(delta.vpnSamples > 0 ? fmt(delta.vpnMedian) : "—", 0.19f,
                    delta.vpnSamples > 0 ? p.text : p.textFaint, false));
            row.addView(cell(delta.directSamples > 0 ? fmt(delta.directMedian) : "—", 0.19f,
                    delta.directSamples > 0 ? p.text : p.textFaint, false));
            row.addView(cell(delta.extraText() + " " + delta.winner(), 0.2f, p.textDim, false));
            column.addView(row);
        }
        return column;
    }

    private View rankingBlock(UiSettings.Palette p) {
        LinearLayout column = Widgets.column(getContext());
        if (runs.isEmpty()) {
            column.addView(Widgets.text(getContext(), "No completed runs on this session.", 9f, p.textFaint));
            return column;
        }
        for (RunSummary run : runs) {
            column.addView(Widgets.text(getContext(), run.pathLabel, 9f, p.accent));
            for (String targetKey : targetKeys(run)) {
                List<ResultRow> rows = run.rowsFor(targetKey);
                int shown = 0;
                for (ResultRow row : rows) {
                    if (row.rank <= 0) continue;
                    if (shown >= 3) break;
                    column.addView(Widgets.text(getContext(),
                            "  " + row.rank + ". " + row.resolver.name + " · " + fmt(row.median)
                                    + " ms · jitter " + fmt(row.jitter) + " · "
                                    + Math.round(100.0 - row.successRate * 100.0) + "% loss",
                            8.5f, p.textDim));
                    shown++;
                }
                if (shown == 0) {
                    column.addView(Widgets.text(getContext(), "  no ranked resolver for " + targetKey,
                            8.5f, p.textFaint));
                }
            }
        }
        return column;
    }

    private static List<String> targetKeys(RunSummary run) {
        List<String> keys = new ArrayList<>();
        for (com.onlyicing.dnsconsole.engine.TargetService target : run.targets) keys.add(target.key);
        return keys;
    }

    private View exportRow(UiSettings.Palette p) {
        LinearLayout row = Widgets.row(getContext());
        row.setPadding(0, Widgets.dp(ctx, 10), 0, 0);
        TextView csv = Widgets.action(getContext(), "COPY COMPARISON CSV", p.text);
        csv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onCopy("Pinglens comparison",
                        comparison == null ? reportText() : comparison.csv() + "\n" + reportText());
            }
        });
        row.addView(csv);
        TextView copyReport = Widgets.action(getContext(), "COPY DIAGNOSTICS", p.text);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = Widgets.dp(ctx, 6);
        copyReport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onCopy("Pinglens network diagnostics", reportText());
            }
        });
        row.addView(copyReport, params);
        return row;
    }

    /** Plain-text diagnostics, including the limitations of each method. */
    public String reportText() {
        StringBuilder sb = new StringBuilder();
        sb.append("Pinglens network diagnostics\n");
        sb.append("Networks: ").append(facts.summary()).append('\n');
        if (!networkSummary.isEmpty()) sb.append("Run context: ").append(networkSummary).append('\n');
        for (NetworkAdvisor.Finding finding : findings()) {
            sb.append("- [").append(finding.severity).append("] ").append(finding.line()).append('\n');
        }
        sb.append("VPN path: ").append(vpnState.isEmpty() ? "not used" : vpnState).append('\n');
        sb.append("Direct path: ").append(directState.isEmpty() ? "not used" : directState).append('\n');
        if (vpnMtu != null) {
            sb.append("VPN MTU ").append(vpnMtu.describe()).append('\n')
                    .append("  method: ").append(vpnMtu.method).append('\n')
                    .append("  limits: ").append(vpnMtu.note).append('\n');
        }
        if (directMtu != null) {
            sb.append("Direct MTU ").append(directMtu.describe()).append('\n')
                    .append("  method: ").append(directMtu.method).append('\n')
                    .append("  limits: ").append(directMtu.note).append('\n');
        }
        sb.append(MtuDiagnostics.overheadNote(vpnMtu, directMtu)).append('\n');
        sb.append("Method note: local MTU comes from the platform; the path value is the largest"
                + " EDNS0-padded DNS query that was answered, which is a lower bound and not a"
                + " full path-MTU discovery (Android cannot send DF-marked probes without root).\n");
        return sb.toString();
    }

    private TextView cell(String text, float weight, int color, boolean bold) {
        TextView view = Widgets.text(getContext(), text, 8.5f, color);
        view.setSingleLine(true);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (bold) view.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        view.setLayoutParams(params);
        return view;
    }

    private static String fmt(double value) {
        return String.format(Locale.US, "%.1f", value);
    }
}
