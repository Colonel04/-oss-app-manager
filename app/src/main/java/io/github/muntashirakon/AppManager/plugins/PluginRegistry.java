// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.plugins;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Process;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import io.github.muntashirakon.AppManager.BuildConfig;
import io.github.muntashirakon.AppManager.utils.DigestUtils;

final class PluginRegistry {
    static final String ACTION = "com.boss.appmanager.analysis.ANALYZE_SMALI";
    static final String MIME = "application/vnd.boss.smali+json";
    static final String VERSION = "com.boss.appmanager.analysis.VERSION";
    static final String WORKSPACE = "com.smaliworkspace.android";

    // Add package -> independently verified current signer SHA-256 only after review.
    // The CP46 source revision is not a certificate. Never learn trust from discovery.
    private static final Map<String, String> APPROVED;

    static {
        Map<String, String> approved = new HashMap<>();
        for (String entry : BuildConfig.ANALYSIS_SIGNERS.split(",")) {
            if (entry.isEmpty()) continue;
            String[] pair = entry.split(" ");
            approved.put(pair[0], pair[1]);
        }
        APPROVED = Collections.unmodifiableMap(approved);
    }

    private final Context context;
    private final PackageManager pm;
    private final SharedPreferences preferences;
    private final Map<String, String> pins;

    PluginRegistry(Context context) {
        this(context, APPROVED);
    }

    PluginRegistry(Context context, Map<String, String> pins) {
        this.context = context.getApplicationContext();
        this.pins = pins;
        pm = context.getPackageManager();
        preferences = this.context.getSharedPreferences("analysis-plugins", Context.MODE_PRIVATE);
    }

    static final class Plugin {
        final String name;
        final int uid;
        final ComponentName component;
        final String digest;
        final boolean verified;
        final boolean enabled;

        Plugin(String name, int uid, ComponentName component, String digest, boolean verified, boolean enabled) {
            this.name = name;
            this.uid = uid;
            this.component = component;
            this.digest = digest;
            this.verified = verified;
            this.enabled = enabled;
        }

        boolean usable() {
            return component != null && verified && enabled;
        }

        String key() {
            return name + ":" + digest + ":" + component;
        }
    }

    private List<ResolveInfo> handlers(String pkg) {
        Intent probe = new Intent(ACTION).setType(MIME).setPackage(pkg);
        return pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY | PackageManager.GET_META_DATA);
    }

    List<Plugin> discover() {
        Set<String> names = new TreeSet<>(pins.keySet());
        names.add(WORKSPACE);
        for (ResolveInfo info : handlers(null)) {
            if (info.activityInfo != null && info.activityInfo.packageName != null) {
                names.add(info.activityInfo.packageName);
            }
        }
        List<Plugin> plugins = new ArrayList<>();
        for (String pkg : names) plugins.add(inspect(pkg));
        return plugins;
    }

    static String signer(PackageInfo info) {
        Signature[] signatures;
        if (Build.VERSION.SDK_INT >= 28) {
            if (info.signingInfo == null) return null;
            signatures = info.signingInfo.getApkContentsSigners();
        } else {
            signatures = info.signatures;
        }
        if (signatures == null || signatures.length != 1 || signatures[0] == null) return null;
        byte[] cert = signatures[0].toByteArray();
        if (cert.length == 0) return null;
        return DigestUtils.getHexDigest(DigestUtils.SHA_256, cert).toLowerCase(Locale.ROOT);
    }

    Plugin inspect(String pkg) {
        int uid = -1;
        try {
            PackageInfo info = pm.getPackageInfo(pkg, Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
            uid = info.applicationInfo.uid;
            long version = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            if ((info.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
                    || (WORKSPACE.equals(pkg) && version < 4)) {
                return new Plugin(pkg, uid, null, null, false, false);
            }
            String[] packages = pm.getPackagesForUid(uid);
            if (!pkg.equals(info.packageName) || !pkg.equals(info.applicationInfo.packageName)
                    || pkg.equals(context.getPackageName()) || uid == Process.myUid()
                    || info.sharedUserId != null || packages == null || packages.length != 1
                    || !pkg.equals(packages[0]) || !info.applicationInfo.enabled) {
                return new Plugin(pkg, uid, null, null, false, false);
            }
            String digest = signer(info);
            boolean verified = digest != null && digest.equals(pins.get(pkg));
            List<ResolveInfo> matches = handlers(pkg);
            ComponentName target = null;
            if (matches.size() == 1) {
                ActivityInfo a = matches.get(0).activityInfo;
                if (a != null && pkg.equals(a.packageName) && a.applicationInfo.uid == uid
                        && a.name != null && a.enabled && a.exported && a.permission == null
                        && a.metaData != null && Integer.valueOf(1).equals(a.metaData.get(VERSION))) {
                    target = new ComponentName(pkg, a.name);
                }
            }
            Plugin candidate = new Plugin(pkg, uid, target, digest, verified, false);
            return new Plugin(pkg, uid, target, digest, verified, target != null && verified
                    && preferences.getBoolean(candidate.key(), false));
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return new Plugin(pkg, uid, null, null, false, false);
        }
    }

    boolean current(Plugin expected) {
        Plugin now = inspect(expected.name);
        return now.usable() && now.uid == expected.uid && now.key().equals(expected.key());
    }

    void enable(Plugin plugin, boolean enabled) {
        Plugin now = inspect(plugin.name);
        if (enabled && (!now.verified || now.component == null || now.uid != plugin.uid
                || !now.key().equals(plugin.key()))) throw new SecurityException();
        preferences.edit().putBoolean(plugin.key(), enabled).apply();
        if (!enabled) AnalysisProvider.cancel(context);
    }
}
