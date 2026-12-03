package com.onlyicing.dnsconsole.ui;

import android.graphics.Paint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.onlyicing.dnsconsole.R;
import com.onlyicing.dnsconsole.engine.ResultRow;

import java.util.ArrayList;
import java.util.List;

/**
 * One compact row per resolver: rank, name and address, country with its confidence, the
 * profile score, and a metric strip (DNS median, P95, jitter, loss, TCP handshake,
 * samples). Everything that does not fit stays in the detail dialog, which the row still
 * opens on tap.
 *
 * <p>The strip wraps instead of clipping, so the same row stays readable at large text
 * scales and on narrow screens; unavailable metrics are em dashes, not zeros.</p>
 */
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

    /** Payload for a country-only repaint: keeps scroll position, selection and sorting. */
    public static final Object PAYLOAD_COUNTRY = new Object();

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

    /** Repaints every row's flag and country text after a verdict arrived. */
    public void notifyCountryChanged() {
        for (int i = 0; i < rows.size(); i++) notifyItemChanged(i, PAYLOAD_COUNTRY);
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_result, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position,
                                 @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && payloads.contains(PAYLOAD_COUNTRY)) {
            bindCountry(holder, rows.get(position).data);
            return;
        }
        onBindViewHolder(holder, position);
    }

    /** The flag plus the country label, with no duplicate screen-reader announcement. */
    private void bindCountry(Holder holder, ResultRow data) {
        UiSettings.Palette palette = settings == null ? UiSettings.GRAPHITE : settings.palette();
        holder.country.setText(ResultLine.country(data.resolver));
        holder.country.setTextColor(data.resolver.hasCountry() ? palette.textDim : palette.textFaint);
        holder.flag.bind(data.resolver);
        holder.country.setImportantForAccessibility(holder.flag.showsFlag()
                ? View.IMPORTANT_FOR_ACCESSIBILITY_NO
                : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    @Override
    public void onBindViewHolder(@NonNull final Holder holder, int position) {
        final Row row = rows.get(position);
        ResultRow data = row.data;
        UiSettings.Palette palette = settings == null ? UiSettings.GRAPHITE : settings.palette();

        holder.rank.setText(data.rank > 0 ? "#" + data.rank : ResultLine.ABSENT);
        holder.rank.setTextColor(palette.accent);
        holder.name.setText(data.resolver.name);
        boolean answered = data.hostCount == 0 || data.verifiedHosts >= data.hostCount;
        if (answered) {
            holder.name.setPaintFlags(holder.name.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        } else {
            holder.name.setPaintFlags(holder.name.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        }
        holder.name.setTextColor(data.rank == 1 ? palette.accent : palette.text);
        holder.ip.setText(data.resolver.address);
        // An address is an address in every locale: never reordered beside the flag.
        holder.ip.setTextDirection(View.TEXT_DIRECTION_LTR);
        holder.ip.setTextColor(palette.textFaint);

        bindCountry(holder, data);

        holder.score.setText(ResultLine.score(data));
        holder.score.setTextColor(data.eligible ? palette.textDim : palette.textFaint);

        holder.metrics.setText(ResultLine.metrics(data, palette));
        holder.metrics.setTextColor(palette.textDim);

        holder.itemView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onRowClick.onClick(row);
            }
        });
        if (settings != null) ThemeApplier.applyAppearance(holder.itemView, settings);
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView rank;
        final TextView name;
        final TextView ip;
        final TextView country;
        final CountryFlagView flag;
        final TextView score;
        final TextView metrics;

        Holder(View view) {
            super(view);
            rank = view.findViewById(R.id.result_rank);
            name = view.findViewById(R.id.result_name);
            ip = view.findViewById(R.id.result_ip);
            country = view.findViewById(R.id.result_country_label);
            flag = view.findViewById(R.id.result_country_flag);
            score = view.findViewById(R.id.result_score);
            metrics = view.findViewById(R.id.result_metrics);
        }
    }
}
