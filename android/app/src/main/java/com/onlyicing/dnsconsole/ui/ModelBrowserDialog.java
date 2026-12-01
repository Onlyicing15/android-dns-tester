package com.onlyicing.dnsconsole.ui;

import android.app.Dialog;
import android.content.Context;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.ModelCatalog;
import com.onlyicing.dnsconsole.engine.ModelCatalog.Model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Replaces typing a Free/Paid model name by hand with a live browser of the
 * provider's published list. Nothing is invented: if the fetch or a connectivity
 * test fails, the dialog shows the real error.
 *
 * <p>Rows are built on a {@link LinearLayout} root. The previous version inflated a
 * bare {@code View} as the item root and then cast it to {@code ViewGroup} to attach the
 * cells, which threw {@code ClassCastException: android.view.View cannot be cast to
 * android.view.ViewGroup} as soon as the list bound its first row (i.e. when a filter was
 * tapped or the catalog arrived).</p>
 */
public final class ModelBrowserDialog extends Dialog {

    public interface Listener {
        void onSelect(String provider, String id, String name);
    }

    public static final int FILTER_ALL = -1;
    public static final int FILTER_FREE = 0;
    public static final int FILTER_PAID = 1;

    private final UiSettings ui;
    private final UiSettings.Palette palette;
    private final Listener listener;
    private final List<Model> catalog = new ArrayList<>();
    private List<Model> filtered = new ArrayList<>();
    private RecyclerView list;
    private Adapter adapter;
    private TextView title;
    private TextView count;
    private EditText search;
    private TextView retryButton;
    private TextView filterAll;
    private TextView filterFree;
    private TextView filterPaid;
    private TextView providerText;
    private TextView comboError;
    private TextView testButton;
    private TextView useButton;
    private TextView cancelButton;
    private TextView errorText;
    private TextView modelStatus;

    private int filterMode = FILTER_ALL;
    private Model selectedModel;
    private String lastError = "";
    private final String apiKey;

    public ModelBrowserDialog(Context context, UiSettings settings, String currentModelId,
                              String apiKey, Listener cb) {
        super(context);
        this.ui = settings;
        this.palette = settings.palette();
        this.apiKey = apiKey == null ? "" : apiKey;
        this.listener = cb;
        setTitle("Model browser");
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildContent());
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(palette.bg));
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getContext().getResources().getDisplayMetrics().widthPixels * 0.96f);
            params.height = (int) (getContext().getResources().getDisplayMetrics().heightPixels * 0.92f);
            window.setAttributes(params);
        }
        refreshModels();
    }

    private View buildContent() {
        LinearLayout root = Widgets.column(getContext());
        root.setBackgroundColor(palette.bg);
        int pad = Widgets.dp(getContext(), 12);
        root.setPadding(pad, pad, pad, pad);

        title = Widgets.heading(getContext(), "MODEL BROWSER", palette.text);
        root.addView(title);

        count = Widgets.text(getContext(), "", 11f, palette.textFaint);
        root.addView(count);

        EditText searchField = new EditText(getContext());
        searchField.setHint("free, mistral, glm-4 …");
        searchField.setTextSize(12f);
        searchField.setTextColor(palette.text);
        searchField.setHintTextColor(palette.textFaint);
        searchField.setBackgroundResource(R.drawable.bg_input);
        searchField.setPadding(Widgets.dp(getContext(), 10), Widgets.dp(getContext(), 9),
                Widgets.dp(getContext(), 10), Widgets.dp(getContext(), 9));
        searchField.setSingleLine(true);
        searchField.setInputType(android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | android.text.InputType.TYPE_CLASS_TEXT);
        this.search = searchField;
        searchField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int before, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { applyFilters(s); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        LinearLayout searchRow = Widgets.row(getContext());
        searchRow.setPadding(0, Widgets.dp(getContext(), 4), 0, 0);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.bottomMargin = Widgets.dp(getContext(), 4);
        searchField.setMinimumHeight(Widgets.dp(getContext(), 34));
        searchRow.addView(searchField, sp);
        root.addView(searchRow);

        LinearLayout filters = Widgets.row(getContext());
        filters.setGravity(android.view.Gravity.CENTER_VERTICAL);
        filters.setPadding(0, Widgets.dp(getContext(), 5), 0, Widgets.dp(getContext(), 5));
        filterAll = Widgets.chip(getContext(), "ALL", filterMode == FILTER_ALL, palette.accent, palette.textDim);
        filterAll.setOnClickListener(v -> setFilter(FILTER_ALL));
        filterFree = Widgets.chip(getContext(), "FREE", filterMode == FILTER_FREE, palette.accent, palette.textDim);
        filterFree.setOnClickListener(v -> setFilter(FILTER_FREE));
        filterPaid = Widgets.chip(getContext(), "PAID", filterMode == FILTER_PAID, palette.accent, palette.textDim);
        filterPaid.setOnClickListener(v -> setFilter(FILTER_PAID));
        filters.addView(filterAll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c2.leftMargin = Widgets.dp(getContext(), 5);
        filters.addView(filterFree, c2);
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c3.leftMargin = Widgets.dp(getContext(), 5);
        filters.addView(filterPaid, c3);
        root.addView(filters);

        list = new RecyclerView(getContext());
        list.setLayoutManager(new LinearLayoutManager(getContext()));
        list.setItemAnimator(null);
        list.setOverScrollMode(RecyclerView.OVER_SCROLL_NEVER);
        adapter = new Adapter(model -> {
            selectedModel = model;
            providerText.setText(model.providerLabel() + " · " + model.name);
            adapter.setModels(filtered, selectedModel);
        });
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        errorText = Widgets.text(getContext(), "", 11f, palette.err);
        errorText.setPadding(0, 0, 0, Widgets.dp(getContext(), 6));
        errorText.setVisibility(View.GONE);
        root.addView(errorText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout bottom = Widgets.row(getContext());
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(0, Widgets.dp(getContext(), 4), 0, 0);
        LinearLayout info = Widgets.row(getContext());
        providerText = Widgets.text(getContext(), "", 11f, palette.text);
        providerText.setPadding(Widgets.dp(getContext(), 2), 0, Widgets.dp(getContext(), 6), 0);
        info.addView(providerText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        modelStatus = Widgets.text(getContext(), "", 11f, palette.textDim);
        modelStatus.setPadding(Widgets.dp(getContext(), 6), 0, Widgets.dp(getContext(), 6), 0);
        info.addView(modelStatus);
        bottom.addView(info, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        retryButton = Widgets.action(getContext(), "REFRESH", palette.accent);
        retryButton.setOnClickListener(v -> refreshModels());
        testButton = Widgets.chip(getContext(), "TEST", false, palette.warn, palette.textDim);
        testButton.setOnClickListener(v -> testModel());
        cancelButton = Widgets.chip(getContext(), "CANCEL", false, palette.err, palette.textDim);
        cancelButton.setOnClickListener(v -> dismiss());
        useButton = Widgets.action(getContext(), "USE", palette.onAccent);
        useButton.setBackgroundResource(R.drawable.bg_button_primary);
        useButton.setOnClickListener(v -> useSelected());
        // Shared width with wrapping labels: at 200-300% text the buttons grow in height
        // instead of pushing CANCEL off the edge of the dialog.
        bottom.addView(retryButton, weight(1.3f));
        bottom.addView(testButton, weight(1f));
        bottom.addView(useButton, weight(1f));
        bottom.addView(cancelButton, weight(1f));
        root.addView(bottom);

        comboError = Widgets.text(getContext(), "", 9.5f, palette.err);
        comboError.setPadding(0, Widgets.dp(getContext(), 3), 0, 0);
        comboError.setVisibility(View.GONE);
        root.addView(comboError, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    /** Switching filter only re-derives the list; it never refetches or reopens the dialog. */
    private void setFilter(int mode) {
        filterMode = mode;
        refreshFilterSpans();
        applyFilters(search == null ? "" : search.getText());
    }

    private void refreshFilterSpans() {
        applyChip(filterAll, filterMode == FILTER_ALL);
        applyChip(filterFree, filterMode == FILTER_FREE);
        applyChip(filterPaid, filterMode == FILTER_PAID);
    }

    private void applyChip(TextView chip, boolean on) {
        chip.setBackgroundResource(on ? R.drawable.bg_chip_on : R.drawable.bg_chip_off);
        chip.setTextColor(on ? palette.accent : palette.textDim);
    }

    private void applyFilters(CharSequence searchText) {
        if (adapter == null) return;
        String query = searchText == null ? "" : searchText.toString().trim().toLowerCase(Locale.ROOT);
        List<Model> out = new ArrayList<>();
        for (Model item : catalog) {
            String id = item.id == null ? "" : item.id;
            String name = item.name == null ? "" : item.name;
            String provider = item.provider == null ? "" : item.provider;
            String hay = name.toLowerCase(Locale.ROOT) + " " + provider.toLowerCase(Locale.ROOT)
                    + " " + id.toLowerCase(Locale.ROOT);
            if (!query.isEmpty() && !hay.contains(query)) continue;
            if (filterMode == FILTER_FREE && !item.free) continue;
            if (filterMode == FILTER_PAID && item.free) continue;
            out.add(item);
        }
        out.sort(new Comparator<Model>() {
            @Override public int compare(Model a, Model b) {
                if (a.free != b.free) return a.free ? -1 : 1;
                String an = a.name == null ? "" : a.name;
                String bn = b.name == null ? "" : b.name;
                String ap = a.provider == null ? "" : a.provider;
                String bp = b.provider == null ? "" : b.provider;
                if (a.free) return an.compareToIgnoreCase(bn);
                int p = ap.compareToIgnoreCase(bp);
                if (p != 0) return p;
                return an.compareToIgnoreCase(bn);
            }
        });
        filtered = out;
        // Keep the selection inside the visible list so USE never returns a hidden row.
        if (selectedModel == null || !out.contains(selectedModel)) {
            selectedModel = out.isEmpty() ? null : out.get(0);
        }
        adapter.setModels(filtered, selectedModel);
        providerText.setText(selectedModel == null ? "no model"
                : selectedModel.providerLabel() + " · " + selectedModel.name);
        count.setText(filtered.size() + " models");
        modelStatus.setText(filtered.isEmpty() ? "no models match" : filtered.size() + " models");
        if (providerText == null) return;
        if (lastError.isEmpty()) {
            errorText.setVisibility(View.GONE);
            retryButton.setText("REFRESH");
        } else {
            errorText.setVisibility(View.VISIBLE);
            errorText.setText(lastError);
            retryButton.setText("RETRY");
        }
    }

    private static LinearLayout.LayoutParams weight(float value) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, value);
    }

    private void refreshModels() {
        if (retryButton != null) retryButton.setText("LOADING…");
        ModelCatalog.fetch(apiKey, new ModelCatalog.ModelsCallback() {
            @Override public void onModels(final List<Model> models, final String error) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        showCatalog(models, error);
                    }
                });
            }
        });
    }

    /**
     * Applies a catalog result (or a fetch error) to the open dialog. Public so the
     * filtering/selection behaviour can be tested without a network call, and so the
     * fetch callback and a manual refresh share exactly one code path.
     */
    public void showCatalog(List<Model> models, String error) {
        if (adapter == null) return;
        lastError = error == null ? "" : error;
        catalog.clear();
        if (models != null) {
            for (Model model : models) {
                if (model == null) continue;
                catalog.add(model);
            }
        }
        if (!lastError.isEmpty()) {
            modelStatus.setText(lastError);
            modelStatus.setTextColor(palette.err);
            errorText.setText(lastError);
            errorText.setVisibility(View.VISIBLE);
            retryButton.setText("RETRY");
        } else {
            modelStatus.setTextColor(palette.text);
            errorText.setVisibility(View.GONE);
            retryButton.setText("REFRESH");
        }
        // Re-applying the active filter keeps FREE/PAID selected across a refresh.
        selectedModel = null;
        applyFilters(search == null ? "" : search.getText());
        refreshFilterSpans();
        ensureSelected();
    }

    private void useSelected() {
        if (selectedModel == null) { toast("Tap a model to select it"); return; }
        listener.onSelect(selectedModel.provider, selectedModel.id, selectedModel.name);
        dismiss();
    }

    /** The model currently highlighted, exposed for tests. */
    public Model selectedModel() {
        return selectedModel;
    }

    /** Visible rows after the current query + filter, exposed for tests. */
    public List<Model> visibleModels() {
        return filtered == null ? new ArrayList<>() : new ArrayList<>(filtered);
    }

    private void testModel() {
        if (selectedModel == null) { toast("Tap a model to select it"); return; }
        String id = selectedModel.id;
        if (id == null || id.isEmpty()) { toast("Tap a model to select it"); return; }
        testButton.setText("TESTING…");
        testButton.setBackgroundResource(R.drawable.bg_chip_off);
        testButton.setEnabled(false);
        ModelCatalog.testModel(apiKey, id, new ModelCatalog.TestCallback() {
            @Override public void onResult(final boolean success, final String message) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        testButton.setText(success ? "USABLE" : "NO RESP");
                        testButton.setBackgroundResource(success
                                ? R.drawable.bg_chip_on
                                : R.drawable.bg_chip_off);
                        testButton.setEnabled(true);
                        comboError.setText(message);
                        comboError.setVisibility(View.VISIBLE);
                    }
                });
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
    }

    private void runOnUiThread(Runnable r) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
    }

    private void ensureSelected() {
        if (selectedModel == null && !filtered.isEmpty()) {
            selectedModel = filtered.get(0);
        }
        providerText.setText(selectedModel == null ? "no model"
                : selectedModel.providerLabel() + " · " + selectedModel.name);
        adapter.setModels(filtered, selectedModel);
    }

    private interface OnPick {
        void onPick(Model model);
    }

    private static final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        private List<Model> models = new ArrayList<>();
        private Model selected;
        private final OnPick onPick;

        Adapter(OnPick onPick) { this.onPick = onPick; }

        void setModels(List<Model> next, Model selected) {
            this.models = next == null ? new ArrayList<>() : next;
            this.selected = selected;
            notifyDataSetChanged();
        }

        @Override public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout root = Widgets.column(parent.getContext());
            root.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new Holder(root);
        }

        @Override public void onBindViewHolder(Holder holder, int position) {
            Model model = models.get(position);
            holder.bind(model, selected, onPick);
        }

        @Override public int getItemCount() { return models.size(); }

        static class Holder extends RecyclerView.ViewHolder {
            private final TextView name;
            private final TextView provider;
            private final TextView contextView;
            private final TextView price;
            private final TextView free;

            Holder(LinearLayout itemView) {
                super(itemView);
                Context cx = itemView.getContext();
                LinearLayout row = Widgets.row(cx);
                row.setMinimumHeight(Widgets.dp(cx, 24));
                row.setPadding(Widgets.dp(cx, 6), Widgets.dp(cx, 2),
                        Widgets.dp(cx, 6), Widgets.dp(cx, 2));
                name = cell(cx, 0.34f, 10.5f, 0);
                provider = cell(cx, 0.22f, 9.5f, 4);
                contextView = cell(cx, 0.16f, 9.5f, 4);
                price = cell(cx, 0.2f, 9.5f, 4);
                free = cell(cx, 0.08f, 9.5f, 4);
                row.addView(name);
                row.addView(provider);
                row.addView(contextView);
                row.addView(price);
                row.addView(free);
                itemView.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            /**
             * Cells size with the font scale instead of a fixed 22 dp row: the fixed height
             * clipped the text at larger scales.
             */
            private static TextView cell(Context cx, float weight, float sp, int startPad) {
                TextView view = Widgets.text(cx, "", sp, 0);
                view.setSingleLine(true);
                view.setEllipsize(android.text.TextUtils.TruncateAt.END);
                view.setMinimumHeight(Widgets.dp(cx, 22));
                view.setGravity(android.view.Gravity.CENTER_VERTICAL);
                view.setPadding(Widgets.dp(cx, startPad), Widgets.dp(cx, 2),
                        Widgets.dp(cx, 4), Widgets.dp(cx, 2));
                view.setLayoutParams(new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, weight));
                return view;
            }

            void bind(Model model, Model selected, OnPick onPick) {
                Context cx = itemView.getContext();
                itemView.setOnClickListener(v -> onPick.onPick(model));
                name.setText(model.name == null ? "" : model.name);
                provider.setText(model.providerLabel());
                contextView.setText(model.contextLabel());
                price.setText(model.priceLabel());
                free.setText(model.free ? "free" : "");
                int normal = cx.getColor(R.color.text);
                if (model.equals(selected)) {
                    name.setTextColor(cx.getColor(R.color.on_accent));
                    name.setBackgroundColor(cx.getColor(R.color.accent_soft));
                } else {
                    name.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                    name.setTextColor(normal);
                }
                provider.setTextColor(cx.getColor(R.color.text_dim));
                contextView.setTextColor(cx.getColor(R.color.text_dim));
                price.setTextColor(cx.getColor(R.color.text_dim));
                free.setTextColor(cx.getColor(model.free ? R.color.ok : R.color.text_dim));
            }
        }
    }
}
