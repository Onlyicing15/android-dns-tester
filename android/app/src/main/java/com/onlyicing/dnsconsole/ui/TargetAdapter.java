package com.onlyicing.dnsconsole.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.EdgeResult;
import com.onlyicing.dnsconsole.engine.RunSummary;
import com.onlyicing.dnsconsole.engine.TargetService;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class TargetAdapter extends RecyclerView.Adapter<TargetAdapter.Holder> {

    public interface OnChange {
        void onChange();
    }

    public static final class Item {
        public TargetService target;
        public boolean selected;

        public Item(TargetService target, boolean selected) {
            this.target = target;
            this.selected = selected;
        }
    }

    private final List<Item> items = new ArrayList<>();
    private final OnChange onChange;
    private RunSummary summary;
    private UiSettings settings;

    public TargetAdapter(List<Item> initial, OnChange onChange) {
        this.items.addAll(initial);
        this.onChange = onChange;
    }

    public void setSettings(UiSettings settings) {
        this.settings = settings;
    }

    public List<TargetService> selected() {
        List<TargetService> out = new ArrayList<>();
        for (Item item : items) if (item.selected) out.add(item.target);
        return out;
    }

    public int customIndex() {
        for (int i = 0; i < items.size(); i++) {
            if ("custom".equals(items.get(i).target.key)) return i;
        }
        return -1;
    }

    public void setSummary(RunSummary summary) {
        this.summary = summary;
        notifyDataSetChanged();
    }

    public void setCustomTarget(int index, TargetService target, boolean selected) {
        if (index < 0 || index >= items.size()) return;
        items.get(index).target = target;
        items.get(index).selected = selected;
        notifyItemChanged(index);
        onChange.onChange();
    }

    public int selectedCount() {
        int n = 0;
        for (Item item : items) if (item.selected) n++;
        return n;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_target, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final Holder holder, int position) {
        final Item item = items.get(position);
        holder.name.setText(item.target.name);
        holder.hosts.setText(item.target.hosts.isEmpty()
                ? "add a hostname below" : item.target.hostsLabel());
        holder.check.setChecked(item.selected);
        holder.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                item.selected = !item.selected;
                notifyItemChanged(holder.getAdapterPosition());
                onChange.onChange();
            }
        });

        EdgeResult edge = summary == null ? null : summary.edgeFor(item.target.key);
        if (edge == null) {
            holder.edge.setText("—");
            holder.edgeLabel.setText("edge");
        } else if (edge.hasMeasurement()) {
            holder.edge.setText(String.format(Locale.US, "%.0f", edge.median));
            holder.edgeLabel.setText("ms edge");
        } else {
            holder.edge.setText("✕");
            holder.edgeLabel.setText("unreachable");
        }
        if (settings != null) ThemeApplier.applyAppearance(holder.itemView, settings);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final CheckBox check;
        final TextView name;
        final TextView hosts;
        final TextView edge;
        final TextView edgeLabel;

        Holder(View view) {
            super(view);
            check = view.findViewById(R.id.target_check);
            name = view.findViewById(R.id.target_name);
            hosts = view.findViewById(R.id.target_hosts);
            edge = view.findViewById(R.id.target_edge);
            edgeLabel = view.findViewById(R.id.target_edge_label);
        }
    }
}
