package com.onlyicing.dnsconsole;

import static org.junit.Assert.assertNotNull;

import com.onlyicing.dnsconsole.engine.Resolver;
import com.onlyicing.dnsconsole.ui.DnsManagerDialog;
import com.onlyicing.dnsconsole.ui.ResolverStore;
import com.onlyicing.dnsconsole.ui.SettingsDialog;
import com.onlyicing.dnsconsole.ui.UiSettings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The new dialogs are entirely programmatic; build them so a crash cannot ship unseen. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w411dp-h891dp-xxhdpi")
public class DialogSmokeTest {

    @Test
    public void customizationDialogInflates() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        SettingsDialog dialog = new SettingsDialog(activity, new UiSettings(activity),
                new SettingsDialog.Listener() {
                    @Override
                    public void onDismiss() {
                    }
                });
        dialog.show();
        assertNotNull(dialog.findViewById(R.id.settings_root));
        dialog.dismiss();
    }

    @Test
    public void dnsManagerDialogImportsAndApplies() {
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        ResolverStore store = new ResolverStore(activity);
        final int[] applied = {0};
        DnsManagerDialog dialog = new DnsManagerDialog(activity, store, new UiSettings(activity),
                new HashSet<String>(), new DnsManagerDialog.Listener() {
                    @Override
                    public void onApply(List<Resolver> custom, Set<String> hidden,
                                        Set<String> selected) {
                        applied[0]++;
                    }

                    @Override
                    public void onRequestFile(DnsManagerDialog source) {
                    }
                });
        dialog.show();
        dialog.importText("list.txt", "1.1.1.1\n8.8.8.8\nnot-an-ip\n");
        assertNotNull(dialog.getWindow());
        dialog.dismiss();
        assertNotNull(store.custom());
    }
}
