// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.plugins;

import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.muntashirakon.AppManager.dex.DexClasses;
import io.github.muntashirakon.io.fs.DexFileSystem;
import io.github.muntashirakon.io.fs.VirtualFileSystem;

public final class SmaliPayload {
    public static final int LIMIT = 1024 * 1024;
    static final class TooLarge extends IllegalArgumentException {}
    static final class InvalidClass extends IllegalArgumentException {}
    private static final Pattern CLASS = Pattern.compile("(?m)^[ \\t]*\\.class(?=\\s|$)[^\\r\\n]*");
    private static final Pattern HEADER = Pattern.compile(
            "[ \\t]*\\.class[ \\t]+(?:[a-z-]++[ \\t]++)*+L([\\p{L}\\p{N}_$-]++(?:/[\\p{L}\\p{N}_$-]++)*+);[ \\t]*(?:#.*)?");
    final String name;
    final String apk;
    final String dex;
    private final byte[] data;

    public SmaliPayload(String source, String expected, Uri origin, int start, int end) throws JSONException {
        if (source == null) throw new InvalidClass();
        if (source.length() > LIMIT) throw new TooLarge();
        if (source.indexOf(0) >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(source)) throw new InvalidClass();
        if (source.getBytes(StandardCharsets.UTF_8).length > LIMIT) throw new TooLarge();
        Matcher lines = CLASS.matcher(source);
        if (!lines.find()) throw new InvalidClass();
        Matcher header = HEADER.matcher(lines.group());
        if (!header.matches() || lines.find() || header.group(1).length() > 512) throw new InvalidClass();
        name = header.group(1).replace('/', '.');
        if (expected != null && !name.equals(expected)) throw new InvalidClass();
        JSONObject body = new JSONObject().put("version", 1).put("kind", "smali-class")
                .put("className", name).put("source", source);
        if (start != -1 || end != -1) {
            if (start < 0 || end < start || end > source.length()
                    || splitsPair(source, start) || splitsPair(source, end)) throw new IllegalArgumentException();
            body.put("start", start).put("end", end);
        }

        // Metadata comes only from the live, matching DEX mount, never caller-supplied extras.
        DexClasses classes = mount(origin, name);
        String pkg = classes == null ? null : classes.getSourcePackage();
        String entry = classes == null ? null : classes.getDexEntry(name);
        apk = pkg != null && pkg.length() <= 255 && pkg.matches("[A-Za-z0-9_.]+") ? pkg : null;
        dex = entry != null && entry.matches("[A-Za-z0-9_-]{1,128}\\.dex") ? entry : null;
        if (apk != null) body.put("apkPackage", apk);
        if (classes != null && classes.getSourceDigest() != null
                && classes.getSourceDigest().matches("[a-fA-F0-9]{64}")) {
            body.put("apkSha256", classes.getSourceDigest());
        }
        if (dex != null) body.put("dexEntry", dex);
        data = body.toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > 2 * LIMIT) throw new TooLarge();
    }

    private static boolean splitsPair(String source, int index) {
        return index < source.length() && Character.isLowSurrogate(source.charAt(index));
    }

    private static DexClasses mount(Uri uri, String name) {
        if (uri == null || !VirtualFileSystem.SCHEME.equals(uri.getScheme())
                || !("/" + name.replace('.', '/') + ".smali").equals(uri.getPath())) return null;
        VirtualFileSystem fs = VirtualFileSystem.getFileSystem(Integer.parseInt(uri.getAuthority()));
        return fs instanceof DexFileSystem ? ((DexFileSystem) fs).getDexClasses() : null;
    }

    byte[] bytes() {
        return data.clone();
    }
}
