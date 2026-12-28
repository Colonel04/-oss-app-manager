// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.plugins;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import io.github.muntashirakon.AppManager.R;
import io.github.muntashirakon.AppManager.dex.DexClasses;
import io.github.muntashirakon.AppManager.scanner.ScannerViewModel;
import io.github.muntashirakon.AppManager.utils.ThreadUtils;
import io.github.muntashirakon.dialog.SearchableSingleChoiceDialogBuilder;
import io.github.muntashirakon.io.fs.DexFileSystem;
import io.github.muntashirakon.io.fs.VirtualFileSystem;

public final class AnalysisPlugins {
    private AnalysisPlugins() {}

    public static void manage(Activity activity) {
        PluginRegistry registry = new PluginRegistry(activity);
        List<PluginRegistry.Plugin> plugins = registry.discover();
        String[] rows = new String[plugins.size()];
        for (int i = 0; i < rows.length; i++) {
            PluginRegistry.Plugin p = plugins.get(i);
            rows[i] = activity.getString(R.string.plugin_status, p.name,
                    activity.getString(p.uid < 0 ? R.string.plugin_missing : R.string.plugin_installed),
                    activity.getString(p.component == null ? R.string.plugin_incompatible : R.string.plugin_compatible),
                    activity.getString(p.verified ? R.string.plugin_verified : R.string.plugin_unverified),
                    activity.getString(p.enabled ? R.string.plugin_enabled : R.string.plugin_disabled));
        }
        new MaterialAlertDialogBuilder(activity).setTitle(R.string.plugin_manager)
                .setAdapter(new ArrayAdapter<>(activity, R.layout.item_analysis_plugin, rows), (dialog, i) -> {
                    PluginRegistry.Plugin p = plugins.get(i);
                    MaterialAlertDialogBuilder details = new MaterialAlertDialogBuilder(activity)
                            .setTitle(p.name).setNegativeButton(android.R.string.cancel, null);
                    if (p.component == null || !p.verified) {
                        details.setMessage(R.string.plugin_blocked);
                    } else {
                        details.setMessage(R.string.plugin_approval)
                                .setPositiveButton(p.enabled ? R.string.plugin_disable : R.string.plugin_enable,
                                        (d, which) -> {
                                            try {
                                                registry.enable(p, !p.enabled);
                                                manage(activity);
                                            } catch (RuntimeException e) {
                                                error(activity);
                                            }
                                        });
                    }
                    details.show();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    public static void scan(Activity activity, ScannerViewModel model) {
        List<String> classes = model.getAllClasses();
        if (classes == null || classes.isEmpty()) {
            error(activity);
            return;
        }
        new SearchableSingleChoiceDialogBuilder<>(activity, classes, classes.toArray(new String[0]))
                .setTitle(R.string.plugin_choose_class)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which, name) -> {
                    if (name == null) return;
                    try {
                        Uri uri = model.getUriFromClassName(name);
                        offer(activity, () -> {
                            DexFileSystem fs = (DexFileSystem) VirtualFileSystem.getFileSystem(
                                    Integer.parseInt(uri.getAuthority()));
                            String source = fs.getDexClasses().getLimitedClassContents(name, SmaliPayload.LIMIT);
                            return new SmaliPayload(source, name, uri, -1, -1);
                        });
                    } catch (Exception e) {
                        error(activity);
                    }
                }).show();
    }

    public static void editor(Activity activity, CharSequence text, Uri uri, int start, int end) {
        if (text.length() > SmaliPayload.LIMIT) {
            error(activity, R.string.plugin_too_large);
            return;
        }
        String snapshot = text.toString();
        offer(activity, () -> new SmaliPayload(snapshot, null, uri, start, end));
    }

    private interface Source {
        SmaliPayload read() throws Exception;
    }

    private static void offer(Activity activity, Source source) {
        PluginRegistry registry = new PluginRegistry(activity);
        List<PluginRegistry.Plugin> enabled = new ArrayList<>();
        for (PluginRegistry.Plugin plugin : registry.discover()) {
            if (plugin.usable()) enabled.add(plugin);
        }
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(activity)
                .setNegativeButton(android.R.string.cancel, null);
        if (enabled.isEmpty()) {
            dialog.setMessage(R.string.plugin_none)
                    .setPositiveButton(R.string.plugin_manager, (d, i) -> manage(activity)).show();
            return;
        }
        String[] names = new String[enabled.size()];
        for (int i = 0; i < names.length; i++) names[i] = enabled.get(i).name;
        dialog.setTitle(R.string.plugin_choose).setItems(names, (d, index) ->
                ThreadUtils.postOnBackgroundThread(() -> {
                    try {
                        SmaliPayload payload = source.read();
                        activity.runOnUiThread(() -> confirm(activity, registry, enabled.get(index), payload));
                    } catch (Exception e) {
                        activity.runOnUiThread(() -> error(activity, preparationError(e)));
                    }
                })).show();
    }

    static void confirm(Activity activity, PluginRegistry registry, PluginRegistry.Plugin plugin,
                        SmaliPayload payload) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        String unknown = activity.getString(R.string.plugin_unknown);
        new MaterialAlertDialogBuilder(activity).setTitle(R.string.plugin_send_title)
                .setMessage(activity.getString(R.string.plugin_disclosure, plugin.name, payload.name,
                        payload.apk == null ? unknown : payload.apk, payload.dex == null ? unknown : payload.dex))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.plugin_send, (dialog, which) -> {
                    try {
                        Intent intent = AnalysisProvider.prepare(activity, registry, plugin, payload);
                        activity.startActivity(intent);
                    } catch (RuntimeException e) {
                        AnalysisProvider.cancel(activity);
                        error(activity, R.string.plugin_transfer_failed);
                    }
                }).show();
    }

    static int preparationError(Exception e) {
        if (e instanceof DexClasses.ClassTooLargeException || e instanceof SmaliPayload.TooLarge) return R.string.plugin_too_large;
        if (e instanceof SmaliPayload.InvalidClass) return R.string.plugin_invalid_class;
        return R.string.plugin_prepare_failed;
    }

    private static void error(Activity activity) { error(activity, R.string.plugin_error); }
    private static void error(Activity activity, int message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }
}
