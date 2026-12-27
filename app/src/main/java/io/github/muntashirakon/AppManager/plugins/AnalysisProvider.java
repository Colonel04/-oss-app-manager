// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.plugins;

import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;

import io.github.muntashirakon.AppManager.BuildConfig;

/** One pending, recipient-bound capability per host process. Never accepts a filesystem path. */
public final class AnalysisProvider extends ContentProvider {
    static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".analysis";
    static final long TTL = 60_000;
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final Handler TIMER = new Handler(Looper.getMainLooper());
    private static Lease pending;

    private static final class Lease {
        final Uri uri = new Uri.Builder().scheme("content").authority(AUTHORITY)
                .appendPath("v1").appendPath(UUID.randomUUID().toString()).build();
        final long expires = SystemClock.elapsedRealtime() + TTL;
        final PluginRegistry registry;
        final PluginRegistry.Plugin recipient;
        final byte[] data;

        Lease(PluginRegistry registry, PluginRegistry.Plugin recipient, SmaliPayload payload) {
            this.registry = registry;
            this.recipient = recipient;
            data = payload.bytes();
        }
    }

    static synchronized Intent prepare(Context context, PluginRegistry registry,
                                       PluginRegistry.Plugin recipient, SmaliPayload payload) {
        if (!registry.current(recipient)) throw new SecurityException();
        cancel(context);
        Lease lease = new Lease(registry, recipient, payload);
        pending = lease;
        Uri uri = lease.uri;
        Context app = context.getApplicationContext();
        // Capture only the URI, so cancellation immediately releases the source.
        TIMER.postDelayed(() -> expire(app, uri), TTL);
        Intent intent = new Intent(PluginRegistry.ACTION)
                .setComponent(recipient.component)
                .setDataAndType(uri, PluginRegistry.MIME)
                .addFlags(READ);
        intent.setClipData(ClipData.newRawUri("Smali", uri));
        return intent;
    }

    private static synchronized void expire(Context context, Uri uri) {
        if (pending != null && pending.uri.equals(uri)) cancel(context);
    }

    static synchronized void cancel(Context context) {
        if (pending != null) {
            Uri uri = pending.uri;
            pending = null;
            context.revokeUriPermission(uri, READ);
        }
    }

    static synchronized byte[] consume(Context context, Uri uri, String mode, int caller)
            throws FileNotFoundException {
        Lease lease = pending;
        if (lease == null || !lease.uri.equals(uri) || !"r".equals(mode)
                || caller != lease.recipient.uid) throw new FileNotFoundException();
        cancel(context);
        if (!lease.registry.current(lease.recipient) || SystemClock.elapsedRealtime() >= lease.expires) {
            throw new FileNotFoundException();
        }
        return lease.data;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        int caller = Binder.getCallingUid();
        long identity = Binder.clearCallingIdentity();
        try {
            Context context = getContext();
            byte[] data = consume(context, uri, mode, caller);
            // Unlink the empty file before writing any source. Only an O_RDONLY descriptor escapes.
            File file = File.createTempFile("analysis-", ".tmp", context.getCacheDir());
            try (FileOutputStream out = new FileOutputStream(file);
                 ParcelFileDescriptor read = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)) {
                if (!file.delete()) throw new IOException();
                out.write(data);
                return ParcelFileDescriptor.dup(read.getFileDescriptor());
            } finally {
                if (file.exists()) file.delete();
            }
        } catch (IOException | RuntimeException ignored) {
            throw new FileNotFoundException("Analysis transfer unavailable");
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return PluginRegistry.MIME; }
    @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        return null;
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
        throw new UnsupportedOperationException();
    }
}
