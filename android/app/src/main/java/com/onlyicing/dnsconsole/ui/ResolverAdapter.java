package com.onlyicing.dnsconsole.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.Resolver;

import java.util.ArrayList;
import java.util.List;

public final class ResolverAdapter extends RecyclerView.Adapter<ResolverAdapter.Holder> {

    public interface OnChange {
        void onChange();
    }

    public static final class Item {
        public Resolver resolver;
        public boolean selected;

        public Item(Resolver resolver, boolean selected) {
            this.resolver = resolver;
            this.selected = selected;
        }
    }

    private final List<Item> items = new ArrayList<>();
    private final OnChange onChange;
    private UiSettings settings;

    public ResolverAdapter(List<Item> initial, OnChange onChange) {
        this.items.addAll(initial);
        this.onChange = onChange;
    }

    public void setSettings(UiSettings settings) {
        this.settings = settings;
    }

    public List<Resolver> selected() {
        List<Resolver> out = new ArrayList<>();
        for (Item item : items) if (item.selected) out.add(item.resolver);
        return out;
    }

    public void selectAll(boolean selected) {
        for (Item item : items) item.selected = selected;
        notifyDataSetChanged();
        onChange.onChange();
    }

    public void add(Resolver resolver, boolean selected) {
        items.add(new Item(resolver, selected));
        notifyItemInserted(items.size() - 1);
        onChange.onChange();
    }

    public int size() {
        return items.size();
    }

    /** Replaces the whole list, used when the DNS manager applies its edits. */
    public void setItems(List<Item> next) {
        items.clear();
        items.addAll(next);
        notifyDataSetChanged();
        onChange.onChange();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_resolver, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final Holder holder, int position) {
        final Item item = items.get(position);
        holder.name.setText(item.resolver.name);
        String address = item.resolver.address;
        if (item.resolver.system) address = address + "  · device";
        holder.address.setText(address);
        holder.address.setTextDirection(View.TEXT_DIRECTION_LTR);
        holder.flag.bind(item.resolver);
        holder.flag.setVisibility(holder.flag.showsFlag()
                ? View.VISIBLE : View.INVISIBLE);
        holder.provider.setText(item.resolver.provider);
        holder.check.setChecked(item.selected);
        if (settings != null) ThemeApplier.applyAppearance(holder.itemView, settings);
        holder.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                item.selected = !item.selected;
                notifyItemChanged(holder.getAdapterPosition());
                onChange.onChange();
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final CheckBox check;
        final TextView name;
        final TextView address;
        final TextView provider;
        final CountryFlagView flag;

        Holder(View view) {
            super(view);
            check = view.findViewById(R.id.resolver_check);
            name = view.findViewById(R.id.resolver_name);
            address = view.findViewById(R.id.resolver_address);
            provider = view.findViewById(R.id.resolver_provider);
            flag = view.findViewById(R.id.resolver_country_flag);
        }
    }
}
