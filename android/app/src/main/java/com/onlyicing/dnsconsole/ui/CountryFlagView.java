package com.onlyicing.dnsconsole.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ImageView;

import com.onlyicing.dnsconsole.engine.CountryVerdict;
import com.onlyicing.dnsconsole.engine.Resolver;

/**
 * The compact flag beside a resolver address.
 *
 * <p>One view, six states, and one rule: a flag is drawn only for an agreed country code
 * that resolves to a bundled vector. STALE keeps the last known flag dimmed to
 * {@link #STALE_ALPHA} with {@code " · stale"} in the row text (dimming alone is not a
 * guarantee anyone can see); DISPUTED, FAILED, UNKNOWN and PRIVATE show no flag at all
 * and never borrow a previous country's image.</p>
 */
public final class CountryFlagView extends ImageView {

    /** Dimming applied to a stale flag: a second cue, never the only one. */
    public static final float STALE_ALPHA = 0.4f;

    public CountryFlagView(Context context) {
        super(context);
        init();
    }

    public CountryFlagView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public CountryFlagView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setScaleType(ScaleType.FIT_CENTER);
        setAdjustViewBounds(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    /** Binds a resolver's applied country state. */
    public void bind(Resolver resolver) {
        if (resolver == null) {
            bind(CountryVerdict.Status.UNKNOWN, null, null, null, 0L);
            return;
        }
        bind(CountryFlags.statusOf(resolver), resolver.countryCode, resolver.countryName,
                resolver.countryConfidence, resolver.countryCheckedAt);
    }

    /**
     * Binds an explicit state. {@code lastChecked} is the record timestamp used for the
     * stale description; pass 0 when it is unknown.
     */
    public void bind(CountryVerdict.Status status, String code, String name, String confidence,
                     long lastChecked) {
        CountryVerdict.Status state = status == null ? CountryVerdict.Status.UNKNOWN : status;
        Integer drawable = null;
        if (state == CountryVerdict.Status.FRESH || state == CountryVerdict.Status.STALE) {
            drawable = CountryFlags.of(code);
        }
        setContentDescription(CountryFlags.describe(state, code, name, confidence, lastChecked,
                System.currentTimeMillis()));
        if (drawable == null) {
            setImageDrawable(null);
            setAlpha(1f);
            // Keeps the row geometry stable; no image means no flag, never a stand-in.
            setVisibility(View.INVISIBLE);
            return;
        }
        setVisibility(View.VISIBLE);
        setImageResource(drawable);
        setAlpha(state == CountryVerdict.Status.STALE ? STALE_ALPHA : 1f);
    }

    /** True when a flag image is actually shown for the current state. */
    public boolean showsFlag() {
        return getVisibility() == View.VISIBLE && getDrawable() != null;
    }
}
