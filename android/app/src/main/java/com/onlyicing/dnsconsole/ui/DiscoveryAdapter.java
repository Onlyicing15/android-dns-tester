package com.onlyicing.dnsconsole.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.ScanSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Live screening rows for the discovery dialog; updates in place while a scan runs. */
public final class DiscoveryAdapter extends RecyclerView.Adapter<DiscoveryAdapter.Holder> {

    private final List<ScanSession.ScreeningRow> rows = new ArrayList<>();

    public void setRows(List<ScanSession.ScreeningRow> next) {
        rows.clear();
        rows.addAll(next);
        notifyDataSetChanged();
    }

    public void update(ScanSession.ScreeningRow row) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).resolver.key().equals(row.resolver.key())) {
                rows.set(i, row);
                notifyItemChanged(i);
                return;
            }
        }
        rows.add(row);
        notifyItemInserted(rows.size() - 1);
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_discovery, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ScanSession.ScreeningRow row = rows.get(position);
        holder.name.setText(row.resolver.name);
        String sub = row.resolver.address;
        String country = row.countryLabel();
        sub += "  ·  " + country;
        holder.detail.setText(sub);
        holder.flag.bind(row.resolver);
        holder.median.setText(row.samples.isEmpty() ? "—"
                : String.format(Locale.US, "%.1f", row.median));
        holder.samples.setText(row.samples.size() + "/" + row.attempts());
        String stage;
        switch (row.stage) {
            case DONE:
                stage = "deep";
                break;
            case DEEPENING:
                stage = "deep…";
                break;
            case SKIPPED:
                stage = "no reply";
                break;
            default:
                stage = "screened";
                break;
        }
        holder.stage.setText(stage);
        holder.stage.setTextColor(ContextCompat.getColor(holder.itemView.getContext(),
                row.stage == ScanSession.Stage.SKIPPED ? R.color.err
                        : row.stage == ScanSession.Stage.DONE ? R.color.ok : R.color.text_faint));
        if (!row.note.isEmpty() && row.stage == ScanSession.Stage.SKIPPED) {
            holder.detail.setText(sub + "  ·  " + row.note);
        }
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView detail;
        final TextView median;
        final TextView samples;
        final TextView stage;
        final CountryFlagView flag;

        Holder(View view) {
            super(view);
            name = view.findViewById(R.id.discovery_name);
            detail = view.findViewById(R.id.discovery_detail);
            median = view.findViewById(R.id.discovery_median);
            samples = view.findViewById(R.id.discovery_samples);
            stage = view.findViewById(R.id.discovery_stage);
            flag = view.findViewById(R.id.discovery_country_flag);
        }
    }
}
