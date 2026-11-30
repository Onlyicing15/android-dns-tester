package com.onlyicing.dnsconsole.ui;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.engine.Catalog;
import com.onlyicing.dnsconsole.engine.DnsListParser;
import com.onlyicing.dnsconsole.engine.Resolver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Full resolver workflow: import TXT/CSV/JSON, paste thousands of lines, search,
 * filter, bulk-select, edit, hide/delete, favorite and save named collections.
 * Everything the dialog changes is persisted by {@link ResolverStore} when applied.
 */
public final class DnsManagerDialog extends Dialog {

    public interface Listener {
        void onApply(List<Resolver> custom, Set<String> hidden, Set<String> selected);

        void onRequestFile(DnsManagerDialog dialog);
    }

    private static final int FILTER_ALL = 0;
    private static final int FILTER_FILTER_FAV = 1;
    private static final int FILTER_CUSTOM = 2;

    private final ResolverStore store;
    private final Listener listener;
    private final UiSettings.Palette palette;
    private final List<Resolver> builtins = new ArrayList<>(Catalog.resolvers());
    private final List<Resolver> custom;
    private final Set<String> hidden;
    private final Set<String> favorites;
    private final Set<String> selected;
    private final List<Resolver> visible = new ArrayList<>();
    /** Adapter payload: a {@link String} is a provider header, a Resolver is a row. */
    private final List<Object> entries = new ArrayList<>();

    private ManagerAdapter adapter;
    private TextView status;
    private TextView count;
    private EditText search;
    private boolean grouped;
    private int filter = FILTER_ALL;
    private final TextView[] filterChips = new TextView[3];

    public DnsManagerDialog(Context context, ResolverStore store, UiSettings ui,
                            Set<String> selectedAddresses, Listener listener) {
        super(context);
        this.store = store;
        this.listener = listener;
        this.palette = ui.palette();
        this.custom = new ArrayList<>(store.custom());
        this.hidden = new LinkedHashSet<>(store.hidden());
        this.favorites = new LinkedHashSet<>(store.favorites());
        this.selected = new LinkedHashSet<>();
        for (String address : selectedAddresses) selected.add(ResolverStore.normalize(address));
        setTitle("DNS manager");
    }

    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        View content = buildContent();
        setContentView(content);
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(palette.bg));
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = (int) (getContext().getResources().getDisplayMetrics().widthPixels * 0.96f);
            params.height = (int) (getContext().getResources().getDisplayMetrics().heightPixels * 0.92f);
            window.setAttributes(params);
        }
        refresh();
    }

    private View buildContent() {
        LinearLayout root = Widgets.column(getContext());
        root.setBackgroundColor(palette.bg);
        int pad = Widgets.dp(getContext(), 10);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout header = Widgets.row(getContext());
        TextView title = Widgets.heading(getContext(), "DNS MANAGER", palette.text);
        header.addView(title);
        count = Widgets.text(getContext(), "", 10.5f, palette.textFaint);
        count.setPadding(Widgets.dp(getContext(), 8), 0, 0, 0);
        header.addView(count);
        header.addView(new View(getContext()), new LinearLayout.LayoutParams(
                0, 1, 1f));
        TextView apply = Widgets.action(getContext(), "APPLY", palette.onAccent);
        apply.setBackgroundResource(com.onlyicing.dnsconsole.R.drawable.bg_button_primary);
        apply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyAndClose();
            }
        });
        header.addView(apply);
        root.addView(header);

        search = Widgets.field(getContext(), "search name, address or provider",
                palette.text, palette.textFaint);
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count2, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count2) {
                refresh();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(getContext(), 34));
        searchParams.topMargin = Widgets.dp(getContext(), 8);
        root.addView(search, searchParams);

        LinearLayout filters = Widgets.row(getContext());
        filters.setPadding(0, Widgets.dp(getContext(), 6), 0, Widgets.dp(getContext(), 4));
        String[] labels = {"ALL", "FAVORITES", "IMPORTED"};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            final TextView chip = Widgets.chip(getContext(), labels[i], i == FILTER_ALL,
                    palette.accent, palette.textDim);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    filter = index;
                    refresh();
                }
            });
            filterChips[i] = chip;
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.rightMargin = Widgets.dp(getContext(), 4);
            filters.addView(chip, params);
        }
        TextView groupChip = Widgets.chip(getContext(), "GROUP PROVIDERS", false,
                palette.accent, palette.textDim);
        groupChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                grouped = !grouped;
                ((TextView) v).setText(grouped ? "GROUPED" : "GROUP PROVIDERS");
                ((TextView) v).setBackgroundResource(grouped
                        ? com.onlyicing.dnsconsole.R.drawable.bg_chip_on
                        : com.onlyicing.dnsconsole.R.drawable.bg_chip_off);
                refresh();
            }
        });
        filters.addView(groupChip);
        root.addView(filters);

        RecyclerView list = new RecyclerView(getContext());
        list.setLayoutManager(new LinearLayoutManager(getContext()));
        adapter = new ManagerAdapter();
        list.setAdapter(adapter);
        list.setItemAnimator(null);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        status = Widgets.text(getContext(), "", 9.5f, palette.textFaint);
        status.setPadding(0, Widgets.dp(getContext(), 4), 0, Widgets.dp(getContext(), 6));
        root.addView(status);

        android.widget.HorizontalScrollView actions =
                new android.widget.HorizontalScrollView(getContext());
        actions.setHorizontalScrollBarEnabled(false);
        LinearLayout actionRow = Widgets.row(getContext());
        actionRow.addView(actionButton("IMPORT FILE", new Runnable() {
            @Override
            public void run() {
                listener.onRequestFile(DnsManagerDialog.this);
            }
        }));
        actionRow.addView(actionButton("PASTE", new Runnable() {
            @Override
            public void run() {
                openPasteDialog();
            }
        }));
        actionRow.addView(actionButton("COLLECTIONS", new Runnable() {
            @Override
            public void run() {
                openCollectionsDialog();
            }
        }));
        actionRow.addView(actionButton("EXPORT JSON", new Runnable() {
            @Override
            public void run() {
                copy("DNS list", ResolverStore.exportJson(visible));
                toast("Visible list copied as JSON");
            }
        }));
        actionRow.addView(actionButton("SELECT ALL", new Runnable() {
            @Override
            public void run() {
                for (Resolver resolver : visible) selected.add(ResolverStore.normalize(resolver.address));
                adapter.notifyDataSetChanged();
                updateStatus();
            }
        }));
        actionRow.addView(actionButton("CLEAR", new Runnable() {
            @Override
            public void run() {
                selected.clear();
                adapter.notifyDataSetChanged();
                updateStatus();
            }
        }));
        actionRow.addView(actionButton("DELETE CHECKED", new Runnable() {
            @Override
            public void run() {
                confirmDeleteChecked();
            }
        }));
        actions.addView(actionRow);
        root.addView(actions);
        return root;
    }

    private TextView actionButton(String label, final Runnable action) {
        TextView view = Widgets.action(getContext(), label, palette.accent);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Widgets.dp(getContext(), 32));
        params.rightMargin = Widgets.dp(getContext(), 5);
        view.setLayoutParams(params);
        view.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                action.run();
            }
        });
        return view;
    }

    private void refresh() {
        visible.clear();
        String query = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Resolver> combined = new ArrayList<>();
        for (Resolver resolver : builtins) {
            if (!hidden.contains(ResolverStore.normalize(resolver.address))) combined.add(resolver);
        }
        combined.addAll(custom);
        for (Resolver resolver : combined) {
            if (filter == FILTER_FILTER_FAV && !favorites.contains(ResolverStore.normalize(resolver.address))) {
                continue;
            }
            if (filter == FILTER_CUSTOM && !isCustom(resolver)) continue;
            if (!query.isEmpty()) {
                String haystack = (resolver.name + " " + resolver.address + " " + resolver.provider)
                        .toLowerCase(Locale.ROOT);
                if (!haystack.contains(query)) continue;
            }
            visible.add(resolver);
        }
        Collections.sort(visible, new Comparator<Resolver>() {
            @Override
            public int compare(Resolver a, Resolver b) {
                boolean favA = favorites.contains(ResolverStore.normalize(a.address));
                boolean favB = favorites.contains(ResolverStore.normalize(b.address));
                if (grouped) {
                    int byProvider = a.provider.compareToIgnoreCase(b.provider);
                    if (byProvider != 0) return byProvider;
                }
                if (favA != favB) return favA ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        entries.clear();
        String lastProvider = null;
        for (Resolver resolver : visible) {
            if (grouped) {
                String provider = resolver.provider.isEmpty() ? null : resolver.provider;
                if (lastProvider == null || !lastProvider.equalsIgnoreCase(provider)) {
                    String label = provider == null ? "OTHER"
                            : provider.toUpperCase(Locale.ROOT);
                    entries.add(label);
                    lastProvider = provider;
                }
            }
            entries.add(resolver);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        if (count != null) count.setText(visible.size() + " shown · "
                + selected.size() + " checked");
        for (int i = 0; i < filterChips.length; i++) {
            TextView chip = filterChips[i];
            if (chip == null) continue;
            chip.setBackgroundResource(i == filter
                    ? com.onlyicing.dnsconsole.R.drawable.bg_chip_on
                    : com.onlyicing.dnsconsole.R.drawable.bg_chip_off);
            chip.setTextColor(i == filter ? palette.accent : palette.textDim);
        }
        updateStatus();
    }

    private void updateStatus() {
        if (status == null) return;
        status.setText(custom.size() + " imported · " + store.collections().size()
                + " collections · tap a row to check it, long-press for actions");
    }

    private boolean isCustom(Resolver resolver) {
        String key = ResolverStore.normalize(resolver.address);
        for (Resolver item : custom) {
            if (ResolverStore.normalize(item.address).equals(key)) return true;
        }
        return false;
    }

    private void applyAndClose() {
        // Drop selections for entries that no longer exist.
        Set<String> known = new HashSet<>();
        for (Resolver resolver : builtins) known.add(ResolverStore.normalize(resolver.address));
        for (Resolver resolver : custom) known.add(ResolverStore.normalize(resolver.address));
        Set<String> cleaned = new LinkedHashSet<>();
        for (String address : selected) {
            if (known.contains(address)) cleaned.add(address);
        }
        listener.onApply(new ArrayList<>(custom), new LinkedHashSet<>(hidden), cleaned);
        dismiss();
    }

    // ------------------------------------------------------------- row actions

    private void openRowMenu(final Resolver resolver) {
        final boolean favorite = favorites.contains(ResolverStore.normalize(resolver.address));
        final boolean editable = isCustom(resolver);
        String[] options = editable
                ? new String[]{favorite ? "Remove favorite" : "Add favorite", "Edit name/address", "Delete"}
                : new String[]{favorite ? "Remove favorite" : "Add favorite", "Hide built-in"};
        new AlertDialog.Builder(getContext())
                .setTitle(resolver.name + " · " + resolver.address)
                .setItems(options, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        if (which == 0) {
                            String key = ResolverStore.normalize(resolver.address);
                            if (!favorites.remove(key)) favorites.add(key);
                            store.setFavorites(favorites);
                            refresh();
                        } else if (editable && which == 1) {
                            editResolver(resolver);
                        } else if (editable) {
                            deleteResolver(resolver);
                        } else {
                            hidden.add(ResolverStore.normalize(resolver.address));
                            selected.remove(ResolverStore.normalize(resolver.address));
                            refresh();
                        }
                    }
                })
                .show();
    }

    private void editResolver(final Resolver resolver) {
        LinearLayout box = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 12);
        box.setPadding(pad, pad, pad, 0);
        final EditText name = Widgets.field(getContext(), "display name", palette.text, palette.textFaint);
        name.setText(resolver.name);
        final EditText address = Widgets.field(getContext(), "IPv4 or IPv6 address", palette.text, palette.textFaint);
        address.setText(resolver.address);
        box.addView(Widgets.text(getContext(), "NAME", 9f, palette.textFaint));
        box.addView(name);
        box.addView(Widgets.text(getContext(), "ADDRESS (port 53 is assumed)", 9f, palette.textFaint));
        box.addView(address);
        new AlertDialog.Builder(getContext())
                .setTitle("Edit resolver")
                .setView(box)
                .setPositiveButton("SAVE", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String canonical = DnsListParser.canonicalIp(address.getText().toString());
                        if (canonical == null) {
                            toast("Not a valid IPv4/IPv6 address");
                            return;
                        }
                        String key = ResolverStore.normalize(canonical);
                        for (Resolver other : allResolvers()) {
                            if (!other.equals(resolver)
                                    && ResolverStore.normalize(other.address).equals(key)) {
                                toast("Another entry already uses " + canonical);
                                return;
                            }
                        }
                        int index = indexOfCustom(resolver);
                        if (index < 0) return;
                        String label = name.getText().toString().trim();
                        custom.set(index, new Resolver(label.isEmpty() ? canonical : label, canonical,
                                resolver.provider, false));
                        refresh();
                    }
                })
                .setNegativeButton("CANCEL", null)
                .show();
    }

    private void deleteResolver(Resolver resolver) {
        int index = indexOfCustom(resolver);
        if (index >= 0) custom.remove(index);
        selected.remove(ResolverStore.normalize(resolver.address));
        refresh();
    }

    private int indexOfCustom(Resolver resolver) {
        String key = ResolverStore.normalize(resolver.address);
        for (int i = 0; i < custom.size(); i++) {
            if (ResolverStore.normalize(custom.get(i).address).equals(key)) return i;
        }
        return -1;
    }

    private List<Resolver> allResolvers() {
        List<Resolver> all = new ArrayList<>(builtins);
        all.addAll(custom);
        return all;
    }

    private void confirmDeleteChecked() {
        if (selected.isEmpty()) {
            toast("Nothing is checked");
            return;
        }
        new AlertDialog.Builder(getContext())
                .setTitle("Remove " + selected.size() + " checked entries?")
                .setMessage("Imported entries are deleted. Built-in entries are hidden and can be "
                        + "restored with Reset in the library.")
                .setPositiveButton("REMOVE", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        for (String address : new ArrayList<>(selected)) {
                            for (int i = custom.size() - 1; i >= 0; i--) {
                                if (ResolverStore.normalize(custom.get(i).address).equals(address)) {
                                    custom.remove(i);
                                }
                            }
                            hidden.add(address);
                        }
                        selected.clear();
                        refresh();
                    }
                })
                .setNegativeButton("CANCEL", null)
                .show();
    }

    // ------------------------------------------------------------------ import

    public void importText(String fileName, String text) {
        DnsListParser.Format format = DnsListParser.formatForName(fileName);
        DnsListParser.Result result = DnsListParser.parse(text, format);
        merge(result, fileName);
    }

    private void merge(DnsListParser.Result result, String source) {
        int added = 0;
        int existing = 0;
        for (DnsListParser.Entry entry : result.entries) {
            String key = ResolverStore.normalize(entry.address);
            hidden.remove(key);
            if (findAddress(key)) {
                existing++;
                continue;
            }
            String provider = "imported".equals(entry.provider) && source != null
                    ? source : entry.provider;
            custom.add(new Resolver(entry.name.isEmpty() ? entry.address : entry.name,
                    entry.address, provider == null || provider.isEmpty() ? "imported" : provider, false));
            selected.add(key);
            added++;
        }
        Collections.sort(custom, new Comparator<Resolver>() {
            @Override
            public int compare(Resolver a, Resolver b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        StringBuilder message = new StringBuilder();
        message.append(added).append(" added");
        if (existing > 0) message.append(" · ").append(existing).append(" already present");
        if (result.duplicates > 0) message.append(" · ").append(result.duplicates).append(" duplicates in file");
        if (!result.invalid.isEmpty()) {
            message.append("\n\n").append(result.invalid.size()).append(" invalid entries:\n");
            for (int i = 0; i < Math.min(8, result.invalid.size()); i++) {
                message.append("• ").append(trimmed(result.invalid.get(i))).append('\n');
            }
            if (result.invalid.size() > 8) message.append("…");
        }
        message.append("\n\nOnly IPv4/IPv6 literals are accepted: the test queries the address "
                + "directly on port 53.");
        new AlertDialog.Builder(getContext())
                .setTitle("Import result")
                .setMessage(message.toString())
                .setPositiveButton("OK", null)
                .show();
        refresh();
    }

    private boolean findAddress(String key) {
        for (Resolver resolver : builtins) {
            if (ResolverStore.normalize(resolver.address).equals(key)) return true;
        }
        for (Resolver resolver : custom) {
            if (ResolverStore.normalize(resolver.address).equals(key)) return true;
        }
        return false;
    }

    private void openPasteDialog() {
        LinearLayout box = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 12);
        box.setPadding(pad, pad, pad, 0);
        final EditText input = new EditText(getContext());
        input.setHint("1.1.1.1\nGoogle DNS, 8.8.8.8\nor CSV / JSON");
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setTypeface(Typeface.MONOSPACE);
        input.setTextSize(12f);
        input.setTextColor(palette.text);
        input.setHintTextColor(palette.textFaint);
        input.setBackgroundResource(com.onlyicing.dnsconsole.R.drawable.bg_input);
        input.setMinLines(8);
        input.setPadding(Widgets.dp(getContext(), 8), Widgets.dp(getContext(), 8),
                Widgets.dp(getContext(), 8), Widgets.dp(getContext(), 8));
        box.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Widgets.dp(getContext(), 220)));
        box.addView(Widgets.text(getContext(),
                "TXT: one address per line · CSV: address/name/provider columns · JSON: array of "
                        + "objects with an address key", 9f, palette.textFaint));
        new AlertDialog.Builder(getContext())
                .setTitle("Paste DNS entries")
                .setView(box)
                .setPositiveButton("IMPORT", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        importText("pasted.txt", input.getText().toString());
                    }
                })
                .setNegativeButton("CANCEL", null)
                .show();
    }

    private void openCollectionsDialog() {
        final Map<String, List<Resolver>> collections = store.collections();
        final List<String> names = new ArrayList<>(collections.keySet());
        LinearLayout box = Widgets.column(getContext());
        int pad = Widgets.dp(getContext(), 12);
        box.setPadding(pad, pad, pad, pad);
        if (names.isEmpty()) {
            box.addView(Widgets.text(getContext(), "No saved collections yet.", 11f, palette.textDim));
        }
        for (final String name : names) {
            LinearLayout row = Widgets.row(getContext());
            TextView label = Widgets.text(getContext(), name + "  ·  "
                    + collections.get(name).size() + " entries", 11f, palette.text);
            row.addView(label, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView load = Widgets.chip(getContext(), "LOAD", false, palette.accent, palette.accent);
            load.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    loadCollection(name, collections.get(name));
                }
            });
            TextView delete = Widgets.chip(getContext(), "DELETE", false, palette.err, palette.err);
            delete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    store.deleteCollection(name);
                    toast("Collection deleted");
                    dismiss();
                }
            });
            row.addView(load);
            row.addView(delete);
            row.setPadding(0, Widgets.dp(getContext(), 4), 0, Widgets.dp(getContext(), 4));
            box.addView(row);
        }
        final EditText nameField = Widgets.field(getContext(), "collection name",
                palette.text, palette.textFaint);
        box.addView(Widgets.text(getContext(), "SAVE CHECKED AS", 9f, palette.textFaint));
        box.addView(nameField);
        new AlertDialog.Builder(getContext())
                .setTitle("Collections")
                .setView(new android.widget.ScrollView(getContext()) {{ addView(box); }})
                .setPositiveButton("SAVE", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        List<Resolver> chosen = checkedResolvers();
                        if (chosen.isEmpty()) {
                            toast("Check the entries to save first");
                            return;
                        }
                        if (store.saveCollection(nameField.getText().toString(), chosen)) {
                            toast("Collection saved");
                        } else {
                            toast("Enter a name (max 24 collections)");
                        }
                    }
                })
                .setNegativeButton("CLOSE", null)
                .show();
    }

    private List<Resolver> checkedResolvers() {
        List<Resolver> out = new ArrayList<>();
        for (Resolver resolver : allResolvers()) {
            if (selected.contains(ResolverStore.normalize(resolver.address))) out.add(resolver);
        }
        return out;
    }

    private void loadCollection(String name, List<Resolver> resolvers) {
        int added = 0;
        for (Resolver resolver : resolvers) {
            String key = ResolverStore.normalize(resolver.address);
            hidden.remove(key);
            selected.add(key);
            if (findAddress(key)) continue;
            custom.add(new Resolver(resolver.name, resolver.address, resolver.provider, false));
            added++;
        }
        toast(added + " added from " + name);
        dismiss();
    }

    private void copy(String label, String text) {
        ClipboardManager manager =
                (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager != null) manager.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    private void toast(String message) {
        Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
    }

    private static String trimmed(String value) {
        String clean = value == null ? "" : value.replace('\n', ' ').trim();
        return clean.length() > 70 ? clean.substring(0, 70) + "…" : clean;
    }

    // ----------------------------------------------------------------- adapter

    private final class ManagerAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private static final int TYPE_ROW = 0;
        private static final int TYPE_HEADER = 1;

        @Override
        public int getItemViewType(int position) {
            return entries.get(position) instanceof String ? TYPE_HEADER : TYPE_ROW;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == TYPE_HEADER) {
                TextView header = Widgets.text(getContext(), "", 9.5f, palette.textFaint);
                header.setPadding(Widgets.dp(getContext(), 6), Widgets.dp(getContext(), 7),
                        Widgets.dp(getContext(), 6), Widgets.dp(getContext(), 3));
                header.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
                return new HeaderHolder(header);
            }
            View view = getLayoutInflater().inflate(
                    com.onlyicing.dnsconsole.R.layout.item_resolver, parent, false);
            return new RowHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof HeaderHolder) {
                ((TextView) holder.itemView).setText((String) entries.get(position));
                return;
            }
            final Resolver resolver = (Resolver) entries.get(position);
            final RowHolder row = (RowHolder) holder;
            row.name.setText(resolver.name);
            row.address.setText(resolver.address);
            boolean favorite = favorites.contains(ResolverStore.normalize(resolver.address));
            String tag = (favorite ? "★ " : "") + resolver.provider
                    + (isCustom(resolver) ? "" : " · built-in");
            row.provider.setText(tag);
            row.check.setChecked(selected.contains(ResolverStore.normalize(resolver.address)));
            row.itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String key = ResolverStore.normalize(resolver.address);
                    if (!selected.remove(key)) selected.add(key);
                    row.check.setChecked(selected.contains(key));
                    count.setText(visible.size() + " shown · " + selected.size() + " checked");
                }
            });
            row.itemView.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    openRowMenu(resolver);
                    return true;
                }
            });
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }
    }

    private static final class HeaderHolder extends RecyclerView.ViewHolder {
        HeaderHolder(View view) {
            super(view);
        }
    }

    private final class RowHolder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView address;
        final TextView provider;
        final android.widget.CheckBox check;

        RowHolder(View view) {
            super(view);
            name = view.findViewById(com.onlyicing.dnsconsole.R.id.resolver_name);
            address = view.findViewById(com.onlyicing.dnsconsole.R.id.resolver_address);
            provider = view.findViewById(com.onlyicing.dnsconsole.R.id.resolver_provider);
            check = view.findViewById(com.onlyicing.dnsconsole.R.id.resolver_check);
        }
    }
}
