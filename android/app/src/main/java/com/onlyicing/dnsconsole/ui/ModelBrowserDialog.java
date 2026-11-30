package com.onlyicing.dnsconsole.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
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
    private List<Model> filtered;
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
        ensureSelected();
    }

    private View buildContent() {
        LinearLayout root = Widgets.column(getContext());
        root.setBackgroundColor(palette.bg);
        int pad = Widgets.dp(getContext(), 12);
        root.setPadding(pad, pad, pad, pad);

        title = Widgets.heading(getContext(), "", palette.text);
        root.addView(title);

        count = Widgets.text(getContext(), "", 11f, palette.textFaint);
        root.addView(count);

        EditText searchField = new EditText(getContext());
        searchField.setHint("free, mistral, glm-4 …");
        searchField.setTextSize(12f);
        searchField.setTextColor(palette.text);
        searchField.setHintTextColor(palette.textFaint);
        searchField.setBackgroundResource(com.onlyicing.dnsconsole.R.drawable.bg_input);
        searchField.setPadding(Widgets.dp(getContext(), 10), Widgets.dp(getContext(), 9),
                Widgets.dp(getContext(), 10), Widgets.dp(getContext(), 9));
        searchField.setSingleLine(true);
        searchField.setInputType(android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | android.text.InputType.TYPE_CLASS_TEXT);
        this.search = searchField;
        searchField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int before, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { applyFilters(s.toString()); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        LinearLayout searchRow = Widgets.row(getContext());
        searchRow.setPadding(0, Widgets.dp(getContext(), 4), 0, 0);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(getContext(), 34));
        sp.bottomMargin = Widgets.dp(getContext(), 4);
        searchRow.addView(searchField, sp);
        root.addView(searchRow);

        LinearLayout filters = Widgets.row(getContext());
        filters.setGravity(android.view.Gravity.CENTER_VERTICAL);
        filters.setPadding(0, Widgets.dp(getContext(), 5), 0, Widgets.dp(getContext(), 5));
        filterAll = Widgets.chip(getContext(), "ALL", filterMode == FILTER_ALL, palette.accent, palette.textDim);
        filterAll.setOnClickListener(v -> { filterMode = FILTER_ALL; refreshFilterSpans(); applyFilters(searchField.getText()); });
        filterFree = Widgets.chip(getContext(), "FREE", filterMode == FILTER_FREE, palette.accent, palette.textDim);
        filterFree.setOnClickListener(v -> { filterMode = FILTER_FREE; refreshFilterSpans(); applyFilters(searchField.getText()); });
        filterPaid = Widgets.chip(getContext(), "PAID", filterMode == FILTER_PAID, palette.accent, palette.textDim);
        filterPaid.setOnClickListener(v -> { filterMode = FILTER_PAID; refreshFilterSpans(); applyFilters(searchField.getText()); });
        filters.addView(filterAll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26)));
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26));
        c2.leftMargin = Widgets.dp(getContext(), 5);
        filters.addView(filterFree, c2);
        LinearLayout.LayoutParams c3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 26));
        c3.leftMargin = Widgets.dp(getContext(), 5);
        filters.addView(filterPaid, c3);
        root.addView(filters);

        list = new RecyclerView(getContext());
        list.setLayoutManager(new LinearLayoutManager(getContext()));
        list.setItemAnimator(null);
        list.setOverScrollMode(androidx.recyclerview.widget.RecyclerView.OVER_SCROLL_NEVER);
        adapter = new Adapter(model -> {
            selectedModel = model;
            providerText.setText(model.providerLabel() + " · " + model.name);
            adapter.setModels(filtered == null ? catalog : filtered, selectedModel);
        });
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        errorText = Widgets.text(getContext(), "", 11f, palette.err);
        errorText.setPadding(0, 0, 0, Widgets.dp(getContext(), 6));
        root.addView(errorText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(getContext(), 18)));

        LinearLayout bottom = Widgets.row(getContext());
        bottom.setPadding(0, Widgets.dp(getContext(), 4), 0, 0);
        LinearLayout info = Widgets.row(getContext());
        providerText = Widgets.text(getContext(), "", 11f, palette.text);
        providerText.setPadding(Widgets.dp(getContext(), 2), 0, Widgets.dp(getContext(), 6), 0);
        info.addView(providerText);
        modelStatus = Widgets.text(getContext(), "", 11f, palette.textDim);
        modelStatus.setPadding(0, 0, Widgets.dp(getContext(), 6), 0);
        info.addView(modelStatus);
        bottom.addView(info);
        info.addView(new View(getContext()), new LinearLayout.LayoutParams(0, 1, 1f));

        retryButton = Widgets.action(getContext(), "REFRESH", palette.accent);
        retryButton.setOnClickListener(v -> refreshModels());
        testButton = Widgets.chip(getContext(), "TEST", false, palette.warn, palette.textDim);
        testButton.setOnClickListener(v -> testModel());
        cancelButton = Widgets.chip(getContext(), "CANCEL", false, palette.err, palette.textDim);
        cancelButton.setOnClickListener(v -> dismiss());
        useButton = Widgets.action(getContext(), "USE", palette.onAccent);
        useButton.setBackgroundResource(com.onlyicing.dnsconsole.R.drawable.bg_button_primary);
        useButton.setOnClickListener(v -> useSelected());
        bottom.addView(retryButton);
        bottom.addView(testButton);
        bottom.addView(useButton);
        bottom.addView(cancelButton);
        root.addView(bottom);

        comboError = Widgets.text(getContext(), "", 9.5f, palette.err);
        comboError.setPadding(0, Widgets.dp(getContext(), 3), 0, 0);
        root.addView(comboError, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(getContext(), 16)));
        return root;
    }

    private void refreshFilterSpans() {
        filterAll.setBackgroundResource(filterMode == FILTER_ALL
                ? com.onlyicing.dnsconsole.R.drawable.bg_chip_on
                : com.onlyicing.dnsconsole.R.drawable.bg_chip_off);
        filterAll.setTextColor(filterMode == FILTER_ALL ? palette.accent : palette.textDim);
        filterFree.setBackgroundResource(filterMode == FILTER_FREE
                ? com.onlyicing.dnsconsole.R.drawable.bg_chip_on
                : com.onlyicing.dnsconsole.R.drawable.bg_chip_off);
        filterFree.setTextColor(filterMode == FILTER_FREE ? palette.accent : palette.textDim);
        filterPaid.setBackgroundResource(filterMode == FILTER_PAID
                ? com.onlyicing.dnsconsole.R.drawable.bg_chip_on
                : com.onlyicing.dnsconsole.R.drawable.bg_chip_off);
        filterPaid.setTextColor(filterMode == FILTER_PAID ? palette.accent : palette.textDim);
    }

    private void applyFilters(CharSequence searchText) {
        String query = searchText == null ? "" : searchText.toString().trim().toLowerCase(Locale.ROOT);
        List<Model> out = new ArrayList<>();
        for (Model item : catalog) {
            String id = item.id == null ? "" : item.id;
            String name = item.name == null ? "" : item.name;
            String provider = item.provider == null ? "" : item.provider;
            String hay = name.toLowerCase(Locale.ROOT) + " " + provider.toLowerCase(Locale.ROOT) + " " + id.toLowerCase(Locale.ROOT);
            if (!query.isEmpty() && !hay.contains(query)) continue;
            if (filterMode == FILTER_FREE && !item.free) continue;
            if (filterMode == FILTER_PAID && item.free) continue;
            out.add(item);
        }
        filtered = out;
        filtered.sort(new Comparator<Model>() {
            @Override public int compare(Model a, Model b) {
                if (a.free != b.free) return a.free ? -1 : 1;
                if (a.free) return a.name.compareToIgnoreCase(b.name);
                int p = a.provider.compareToIgnoreCase(b.provider);
                if (p != 0) return p;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        if (selectedModel == null && !filtered.isEmpty()) selectedModel = filtered.get(0);
        adapter.setModels(filtered, selectedModel);
        count.setText(filtered.size() + " models");
        modelStatus.setText(filtered.isEmpty() ? "no models" : filtered.size() + " models");
        retryButton.setText("REFRESH");
        errorText.setVisibility(View.GONE);
    }

    private void refreshModels() {
        ModelCatalog.fetch(null, new ModelCatalog.ModelsCallback() {
            @Override public void onModels(List<Model> models, String error) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (error != null) {
                            errorText.setVisibility(View.VISIBLE);
                            errorText.setText(error);
                            modelStatus.setText(error);
                            modelStatus.setTextColor(palette.err);
                            retryButton.setText("FAILED");
                            modelStatus.setVisibility(View.VISIBLE);
                            return;
                        }
                        catalog.clear();
                        catalog.addAll(models);
                        Model selected = null;
                        for (Model m : catalog) { if (selected != null) break; selected = m; }
                        selectedModel = selected;
                        providerText.setText(selected != null ? selected.provider + " · " + selected.name : "no model");
                        modelStatus.setText(models.size() + " models");
                        modelStatus.setVisibility(View.VISIBLE);
                        modelStatus.setTextColor(palette.text);
                        count.setText(models.size() + " models");
                        retryButton.setText("REFRESH");
                        errorText.setVisibility(View.GONE);
                        filtered = new ArrayList<>(catalog);
                        adapter.setModels(filtered, selectedModel);
                    }
                });
            }
        });
    }

    private void useSelected() {
        if (selectedModel == null) { toast("Tap a model to select it"); return; }
        listener.onSelect(selectedModel.provider, selectedModel.id, selectedModel.name);
        dismiss();
    }

    private void testModel() {
        if (selectedModel == null) { toast("Tap a model to select it"); return; }
        String id = selectedModel.id;
        if (id == null || id.isEmpty()) { toast("Tap a model to select it"); return; }
        testButton.setText("TESTING…");
        testButton.setBackgroundResource(com.onlyicing.dnsconsole.R.drawable.bg_chip_off);
        testButton.setEnabled(false);
        ModelCatalog.testModel(apiKey, id, new ModelCatalog.TestCallback() {
            @Override public void onResult(boolean success, String message) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        testButton.setText(success ? "USABLE" : "NO RESP");
                        testButton.setBackgroundResource(success
                                ? com.onlyicing.dnsconsole.R.drawable.bg_chip_on
                                : com.onlyicing.dnsconsole.R.drawable.bg_chip_off);
                        testButton.setEnabled(true);
                        comboError.setText(message);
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
        if (selectedModel == null) {
            selectedModel = catalog.isEmpty() ? null : catalog.get(0);
            if (selectedModel != null) {
                providerText.setText(selectedModel.provider + " · " + selectedModel.name);
            }
        }
    }

    private interface OnPick {
        void onPick(Model model);
    }

    private static final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        private List<Model> models;
        private Model selected;
        private final OnPick onPick;

        Adapter(OnPick onPick) { this.onPick = onPick; }

        void setModels(List<Model> next, Model selected) {
            this.models = next;
            this.selected = selected;
            notifyDataSetChanged();
        }

        @Override public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            return new Holder(new View(parent.getContext()));
        }

        @Override public void onBindViewHolder(Holder holder, int position) {
            Model model = models.get(position);
            holder.bind(model, selected, onPick);
        }

        @Override public int getItemCount() { return models == null ? 0 : models.size(); }

        static class Holder extends RecyclerView.ViewHolder {
            private final TextView name;
            private final TextView provider;
            private final TextView contextView;
            private final TextView price;
            private final TextView free;

            Holder(View itemView) {
                super(itemView);
                LinearLayout row = new LinearLayout(itemView.getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                row.setPadding(Widgets.dp(itemView.getContext(), 6), 0, Widgets.dp(itemView.getContext(), 6), 0);
                name = Widgets.text(itemView.getContext(), "", 10.5f, Color.parseColor("#E9F0F8"));
                name.setLayoutParams(new LinearLayout.LayoutParams(0, Widgets.dp(itemView.getContext(), 22), 1f));
                name.setPadding(Widgets.dp(itemView.getContext(), 0), 0, Widgets.dp(itemView.getContext(), 4), 0);
                provider = Widgets.text(itemView.getContext(), "", 9.5f, Color.parseColor("#93A5B8"));
                provider.setLayoutParams(new LinearLayout.LayoutParams(Widgets.dp(itemView.getContext(), 80), Widgets.dp(itemView.getContext(), 22)));
                provider.setPadding(Widgets.dp(itemView.getContext(), 4), 0, Widgets.dp(itemView.getContext(), 4), 0);
                contextView = Widgets.text(itemView.getContext(), "", 9.5f, Color.parseColor("#93A5B8"));
                contextView.setLayoutParams(new LinearLayout.LayoutParams(Widgets.dp(itemView.getContext(), 64), Widgets.dp(itemView.getContext(), 22)));
                contextView.setPadding(Widgets.dp(itemView.getContext(), 4), 0, Widgets.dp(itemView.getContext(), 4), 0);
                price = Widgets.text(itemView.getContext(), "", 9.5f, Color.parseColor("#93A5B8"));
                price.setLayoutParams(new LinearLayout.LayoutParams(Widgets.dp(itemView.getContext(), 96), Widgets.dp(itemView.getContext(), 22)));
                price.setPadding(Widgets.dp(itemView.getContext(), 4), 0, Widgets.dp(itemView.getContext(), 4), 0);
                free = Widgets.text(itemView.getContext(), "", 9.5f, Color.parseColor("#93A5B8"));
                free.setLayoutParams(new LinearLayout.LayoutParams(Widgets.dp(itemView.getContext(), 40), Widgets.dp(itemView.getContext(), 22)));
                free.setPadding(Widgets.dp(itemView.getContext(), 4), 0, Widgets.dp(itemView.getContext(), 4), 0);
                row.addView(name);
                row.addView(provider);
                row.addView(contextView);
                row.addView(price);
                row.addView(free);
                ((ViewGroup) itemView).addView(row);
            }

            void bind(Model model, Model selected, OnPick onPick) {
                Context cx = itemView.getContext();
                itemView.setOnClickListener(v -> onPick.onPick(model));
                name.setText(model.name);
                provider.setText(model.providerLabel());
                contextView.setText(model.contextLabel());
                price.setText(model.priceLabel());
                free.setText(model.free ? "free" : "");
                if (model.equals(selected)) {
                    name.setTextColor(cx.getColor(com.onlyicing.dnsconsole.R.color.on_accent));
                    name.setBackgroundColor(cx.getColor(com.onlyicing.dnsconsole.R.color.accent_soft));
                    name.setPadding(Widgets.dp(cx, 6), Widgets.dp(cx, 3), Widgets.dp(cx, 6), Widgets.dp(cx, 3));
                } else {
                    name.setBackgroundColor(Color.TRANSPARENT);
                    name.setPadding(Widgets.dp(cx, 0), 0, Widgets.dp(cx, 4), 0);
                    name.setTextColor(cx.getColor(com.onlyicing.dnsconsole.R.color.text));
                }
            }
        }
    }
}
