package com.onlyicing.dnsconsole.ui;

import android.graphics.Paint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.ResultRow;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ResultsAdapter extends RecyclerView.Adapter<ResultsAdapter.Holder> {

    public interface OnRowClick {
        void onClick(Row row);
    }

    public static final class Row {
        public final ResultRow data;
        public final double edgeMedian;

        public Row(ResultRow data, double edgeMedian) {
            this.data = data;
            this.edgeMedian = edgeMedian;
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private final OnRowClick onRowClick;
    private UiSettings settings;

    public ResultsAdapter(OnRowClick onRowClick) {
        this.onRowClick = onRowClick;
    }

    /** Bound rows are repainted per item so scrolled-in rows follow the live theme. */
    public void setSettings(UiSettings settings) {
        this.settings = settings;
    }

    public void setRows(List<Row> next) {
        rows.clear();
        rows.addAll(next);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_result, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final Holder holder, int position) {
        final Row row = rows.get(position);
        ResultRow data = row.data;
        holder.rank.setText(data.rank > 0 ? "#" + data.rank : "—");
        holder.name.setText(data.resolver.name);
        String sub = data.resolver.address;
        if (data.resolver.hasCountry()) {
            sub = sub + "  ·  " + data.resolver.countryCode
                    + (data.resolver.countryConfidence == null
                    || data.resolver.countryConfidence.isEmpty() ? ""
                    : " " + data.resolver.countryConfidence);
        }
        if (data.verifiedHosts < data.hostCount) {
            sub = sub + "  · no answer";
            holder.name.setPaintFlags(holder.name.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        } else {
            holder.name.setPaintFlags(holder.name.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        }
        holder.ip.setText(sub);

        holder.dns.setText(row.data.samples.isEmpty() ? "—" : ms(data.median));
        holder.jitter.setText(row.data.samples.isEmpty() ? "—" : ms(data.jitter));
        int failed = (int) Math.round(100.0 - data.successRate * 100.0);
        holder.loss.setText(failed + "%");
        holder.loss.setTextColor(ContextCompat.getColor(holder.itemView.getContext(),
                failed == 0 ? R.color.ok : failed < 50 ? R.color.warn : R.color.err));
        if (row.edgeMedian > 0 && !data.samples.isEmpty()) {
            holder.total.setText(ms(data.median + row.edgeMedian));
        } else {
            holder.total.setText("—");
        }
        holder.name.setTextColor(ContextCompat.getColor(holder.itemView.getContext(),
                data.rank == 1 ? R.color.accent : R.color.text));
        holder.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onRowClick.onClick(row);
            }
        });
        if (settings != null) ThemeApplier.applyAppearance(holder.itemView, settings);
    }

    private static String ms(double value) {
        return String.format(Locale.US, "%.1f", value);
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView rank;
        final TextView name;
        final TextView ip;
        final TextView dns;
        final TextView jitter;
        final TextView loss;
        final TextView total;

        Holder(View view) {
            super(view);
            rank = view.findViewById(R.id.result_rank);
            name = view.findViewById(R.id.result_name);
            ip = view.findViewById(R.id.result_ip);
            dns = view.findViewById(R.id.result_dns);
            jitter = view.findViewById(R.id.result_jitter);
            loss = view.findViewById(R.id.result_loss);
            total = view.findViewById(R.id.result_total);
        }
    }
}
