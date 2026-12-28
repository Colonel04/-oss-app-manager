// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.plugins;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import androidx.appcompat.app.AlertDialog;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowBinder;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.shadows.ShadowSigningInfo;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.AppManager.BuildConfig;
import io.github.muntashirakon.AppManager.utils.DigestUtils;
import io.github.muntashirakon.io.Paths;
import io.github.muntashirakon.io.fs.DexFileSystem;
import io.github.muntashirakon.io.fs.VirtualFileSystem;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AnalysisPluginTest {
    private static final String PKG = PluginRegistry.WORKSPACE;
    private static final int UID = 16789;
    private static final String SOURCE = ".class public Ltest/Sample;\n.super Ljava/lang/Object;\n";
    private final Context app = RuntimeEnvironment.getApplication();
    private final ShadowPackageManager pm = shadowOf(app.getPackageManager());
    // Fake PackageManager signing bytes, never installed on a device.
    private final Signature signer = new Signature(new byte[]{1, 9, 4, 2});
    private final String pin = DigestUtils.getHexDigest(DigestUtils.SHA_256, signer.toByteArray());
    private final PluginRegistry registry = new PluginRegistry(app, Collections.singletonMap(PKG, pin));

    private void install(int version, Signature... signatures) throws Exception {
        installBuild(version, 4, 0, signatures);
    }

    private void installBuild(int version, int code, int flags, Signature... signatures) throws Exception {
        PackageInfo info = new PackageInfo();
        info.setLongVersionCode(code);
        info.packageName = PKG;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = PKG;
        info.applicationInfo.flags = flags;
        info.applicationInfo.uid = UID;
        info.applicationInfo.enabled = true;
        info.signingInfo = Shadow.newInstanceOf(SigningInfo.class);
        ShadowSigningInfo shadow = Shadow.extract(info.signingInfo);
        shadow.setSignatures(signatures);
        ActivityInfo activity = new ActivityInfo();
        activity.applicationInfo = info.applicationInfo;
        activity.packageName = PKG;
        activity.name = PKG + ".Receive";
        activity.enabled = activity.exported = true;
        activity.metaData = new Bundle();
        activity.metaData.putInt(PluginRegistry.VERSION, version);
        pm.installPackage(info);
        pm.addOrUpdateActivity(activity);
        pm.setPackagesForUid(UID, PKG);
        IntentFilter filter = new IntentFilter(PluginRegistry.ACTION);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addDataType(PluginRegistry.MIME);
        pm.addIntentFilterForActivity(new android.content.ComponentName(PKG, activity.name), filter);
    }

    private PluginRegistry.Plugin approve() throws Exception {
        install(1, signer);
        registry.enable(registry.inspect(PKG), true);
        return registry.inspect(PKG);
    }

    private SmaliPayload sample() throws Exception {
        return new SmaliPayload(SOURCE, "test.Sample", null, 1, 4);
    }

    @After
    public void cleanUp() {
        AnalysisProvider.cancel(app);
    }

    @Test
    public void discoversCompatibleAppButRequiresPinAndOptIn() throws Exception {
        install(1, signer);
        PluginRegistry production = new PluginRegistry(app);
        assertTrue(production.discover().stream().anyMatch(p -> PKG.equals(p.name)));
        assertFalse(production.inspect(PKG).verified);
        assertThrows(SecurityException.class, () -> production.enable(production.inspect(PKG), true));
        assertTrue(registry.inspect(PKG).verified);
        assertFalse(registry.inspect(PKG).enabled);
        assertNotNull(registry.inspect(PKG).component);
        assertFalse(registry.inspect(PluginRegistry.WORKSPACE).usable());
    }

    @Test
    public void onlyExpectedReleasePinIsCompiled() {
        assertEquals("com.smaliworkspace.android", PKG);
        assertEquals(BuildConfig.DEBUG ? "" : "com.smaliworkspace.android 582cc83b3b09859e354d5d5850f07590e4021da309674eb6d534c81ef44f971d", BuildConfig.ANALYSIS_SIGNERS);
    }

    @Test
    public void minimumWorkspaceRequiresCorrectPackageAndConsent() throws Exception {
        installBuild(1, 4, 0, signer);
        PluginRegistry misplaced = new PluginRegistry(app, Collections.singletonMap("test.other", pin));
        assertFalse(misplaced.inspect(PKG).verified);
        PluginRegistry.Plugin candidate = registry.inspect(PKG);
        assertTrue(candidate.verified);
        assertFalse(candidate.usable());
        registry.enable(candidate, true);
        assertTrue(registry.current(registry.inspect(PKG)));
    }

    @Test
    public void workspaceThreeCannotRedeemExistingGrant() throws Exception {
        PluginRegistry.Plugin p = approve();
        Uri uri = AnalysisProvider.prepare(app, registry, p, sample()).getData();
        pm.removeActivity(p.component);
        installBuild(1, 3, 0, signer);
        assertFalse(registry.inspect(PKG).verified);
        assertThrows(SecurityException.class, () -> registry.enable(registry.inspect(PKG), true));
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, uri, "r", UID));
    }

    @Test
    public void newerWorkspaceStillRequiresExactSignerAndUidOwner() throws Exception {
        installBuild(1, 5, 0, signer);
        assertTrue(registry.inspect(PKG).verified);
        PluginRegistry wrongCert = new PluginRegistry(app, Collections.singletonMap(PKG,
                DigestUtils.getHexDigest(DigestUtils.SHA_256, new byte[]{7})));
        assertFalse(wrongCert.inspect(PKG).verified);
        pm.setPackagesForUid(UID, PKG + ".impostor");
        assertFalse(registry.inspect(PKG).verified);
    }

    @Test
    public void debugReplacementCannotRedeemExistingGrant() throws Exception {
        PluginRegistry.Plugin p = approve();
        Uri uri = AnalysisProvider.prepare(app, registry, p, sample()).getData();
        pm.removeActivity(p.component);
        installBuild(1, 4, ApplicationInfo.FLAG_DEBUGGABLE, signer);
        assertFalse(registry.current(p));
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, uri, "r", UID));
    }

    @Test
    public void signedWorkspaceDowngradeInvalidatesApproval() throws Exception {
        PluginRegistry.Plugin approved = approve();
        assertTrue(registry.current(approved));
        installBuild(1, 1, 0, signer);
        assertFalse(registry.current(approved));
        assertThrows(SecurityException.class, () -> registry.enable(registry.inspect(PKG), true));
    }

    @Test
    public void signedDebugWorkspaceCannotReceive() throws Exception {
        installBuild(1, 4, ApplicationInfo.FLAG_DEBUGGABLE, signer);
        assertFalse(registry.inspect(PKG).verified);
        assertThrows(SecurityException.class, () -> registry.enable(registry.inspect(PKG), true));
    }

    @Test
    public void incompatibleVersionCannotBeEnabled() throws Exception {
        install(2, signer);
        assertNull(registry.inspect(PKG).component);
        assertThrows(SecurityException.class, () -> registry.enable(registry.inspect(PKG), true));
    }

    @Test
    public void substitutedSignerIsRejected() throws Exception {
        install(1, new Signature(new byte[]{2}));
        assertFalse(registry.inspect(PKG).verified);
        assertThrows(SecurityException.class, () -> AnalysisProvider.prepare(app, registry, registry.inspect(PKG), sample()));
    }

    @Test
    public void multipleSignersAreRejected() throws Exception {
        install(1, signer, new Signature(new byte[]{2}));
        assertFalse(registry.inspect(PKG).verified);
    }

    @Test
    public void sharedUidInvalidatesOutstandingTransfer() throws Exception {
        PluginRegistry.Plugin p = approve();
        Uri uri = AnalysisProvider.prepare(app, registry, p, sample()).getData();
        pm.setPackagesForUid(UID, PKG, "test.other");
        assertFalse(registry.current(p));
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, uri, "r", UID));
    }

    @Test
    public void intentHasOnlyOneExactReadGrantAndNoSourceExtras() throws Exception {
        Intent intent = AnalysisProvider.prepare(app, registry, approve(), sample());
        assertEquals(PKG, intent.getComponent().getPackageName());
        assertEquals(PKG + ".Receive", intent.getComponent().getClassName());
        assertEquals(PluginRegistry.ACTION, intent.getAction());
        assertEquals(PluginRegistry.MIME, intent.getType());
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.getFlags());
        assertEquals(1, intent.getClipData().getItemCount());
        assertNull(intent.getExtras());
        Uri uri = intent.getData();
        assertEquals(uri, intent.getClipData().getItemAt(0).getUri());
        assertEquals(BuildConfig.APPLICATION_ID + ".analysis", uri.getAuthority());
        assertFalse(app.getPackageManager().resolveContentProvider(uri.getAuthority(), 0).exported);
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, uri, "rw", UID));
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, uri, "r", UID + 1));
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app,
                Uri.withAppendedPath(uri, "child"), "r", UID));
        JSONObject body = new JSONObject(new String(AnalysisProvider.consume(app, uri, "r", UID), StandardCharsets.UTF_8));
        assertEquals(1, body.getInt("version"));
        assertEquals("test.Sample", body.getString("className"));
        assertEquals(SOURCE, body.getString("source"));
        assertEquals(1, body.getInt("start"));
        assertEquals(4, body.getInt("end"));
        assertFalse(body.has("apkPackage"));
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, uri, "r", UID));
    }

    @Test
    public void replacementExpiryAndDisableRevokeAccess() throws Exception {
        PluginRegistry.Plugin p = approve();
        Uri first = AnalysisProvider.prepare(app, registry, p, sample()).getData();
        Uri second = AnalysisProvider.prepare(app, registry, p, sample()).getData();
        assertNotEquals(first, second);
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, first, "r", UID));
        shadowOf(Looper.getMainLooper()).idleFor(61, TimeUnit.SECONDS);
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, second, "r", UID));
        Uri last = AnalysisProvider.prepare(app, registry, p, sample()).getData();
        registry.enable(p, false);
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, last, "r", UID));
        assertThrows(SecurityException.class, () -> AnalysisProvider.prepare(app, registry, p, sample()));
    }

    @Test
    public void specificPreparationErrorsPreserveLimits() throws Exception {
        assertEquals(1048576, SmaliPayload.LIMIT);
        String exact = SOURCE + new String(new char[SmaliPayload.LIMIT - SOURCE.length()]).replace('\0', 'a');
        assertNotNull(new SmaliPayload(exact, null, null, -1, -1));
        assertNotNull(new SmaliPayload(SOURCE + new String(new char[100000]).replace('\0', '界'), null, null, -1, -1));
        String escaped = SOURCE + new String(new char[SmaliPayload.LIMIT - SOURCE.length()]).replace('\0', '\t');
        assertThrows(SmaliPayload.TooLarge.class, () -> new SmaliPayload(escaped, null, null, -1, -1));
        Exception oversized = assertThrows(SmaliPayload.TooLarge.class,
                () -> new SmaliPayload(exact + "a", null, null, -1, -1));
        assertEquals(io.github.muntashirakon.AppManager.R.string.plugin_too_large, AnalysisPlugins.preparationError(oversized));
        assertEquals(io.github.muntashirakon.AppManager.R.string.plugin_too_large,
                AnalysisPlugins.preparationError(new io.github.muntashirakon.AppManager.dex.DexClasses.ClassTooLargeException()));
        Exception invalid = assertThrows(SmaliPayload.InvalidClass.class,
                () -> new SmaliPayload(SOURCE, "wrong.Name", null, -1, -1));
        assertEquals(io.github.muntashirakon.AppManager.R.string.plugin_invalid_class, AnalysisPlugins.preparationError(invalid));
        assertEquals(io.github.muntashirakon.AppManager.R.string.plugin_prepare_failed,
                AnalysisPlugins.preparationError(new java.io.IOException()));
    }

    @Test
    public void rejectsMalformedOrOversizedSourceAndInvalidSelection() {
        for (String bad : new String[]{"", ".class L../Bad;", SOURCE + SOURCE, SOURCE + "\0",
                SOURCE + "\ud800", SOURCE + new String(new char[SmaliPayload.LIMIT / 3 + 1]).replace('\0', '界')}) {
            assertThrows(IllegalArgumentException.class, () -> new SmaliPayload(bad, null, null, -1, -1));
        }
        assertThrows(IllegalArgumentException.class, () -> new SmaliPayload(SOURCE, "other.Name", null, -1, -1));
        assertThrows(IllegalArgumentException.class, () -> new SmaliPayload(SOURCE, null, null, 10, 9));
        assertThrows(IllegalArgumentException.class, () -> new SmaliPayload(SOURCE, null, null, 0, 9999));
    }

    @Test
    public void scannerIncludesMatchingApkAndDexWithoutPaths() throws Exception {
        File apk = new File(getClass().getResource("/oandbackups/ademar.textlauncher/base.apk").toURI());
        int id = VirtualFileSystem.mount(Uri.fromFile(apk), Paths.get(apk), DexFileSystem.TYPE);
        try {
            DexFileSystem fs = (DexFileSystem) VirtualFileSystem.getFileSystem(id);
            String name = "ademar.textlauncher.Activity";
            assertThrows(io.github.muntashirakon.AppManager.dex.DexClasses.ClassTooLargeException.class, () -> fs.getDexClasses().getLimitedClassContents(name, 8));
            String sha = DigestUtils.getHexDigest(DigestUtils.SHA_256, apk);
            fs.getDexClasses().setSourceIdentity("ademar.textlauncher", sha);
            Uri uri = VirtualFileSystem.getFsRoot(id).findFile("ademar/textlauncher/Activity.smali").getUri();
            SmaliPayload payload = new SmaliPayload(fs.getDexClasses().getLimitedClassContents(name, SmaliPayload.LIMIT), name, uri, -1, -1);
            JSONObject body = new JSONObject(new String(payload.bytes(), StandardCharsets.UTF_8));
            assertEquals("classes.dex", body.getString("dexEntry"));
            assertEquals(sha, body.getString("apkSha256"));
            assertEquals("ademar.textlauncher", body.getString("apkPackage"));
            assertFalse(body.toString().contains(apk.getPath()));
        } finally {
            VirtualFileSystem.unmount(id);
        }
    }

    @Test
    public void confirmationIsRequiredForEachLaunch() throws Exception {
        PluginRegistry.Plugin p = approve();
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        activity.setTheme(com.google.android.material.R.style.Theme_MaterialComponents);
        AnalysisPlugins.confirm(activity, registry, p, sample());
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNull(shadowOf(activity).getNextStartedActivity());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(shadowOf(activity).getNextStartedActivity());
        AnalysisPlugins.confirm(activity, registry, p, sample());
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(p.component, shadowOf(activity).getNextStartedActivity().getComponent());
    }

    @Test
    public void providerOpensOnlyForApprovedUidAndLeavesNoNamedFile() throws Exception {
        Uri uri = AnalysisProvider.prepare(app, registry, approve(), sample()).getData();
        AnalysisProvider provider = Robolectric.setupContentProvider(AnalysisProvider.class, AnalysisProvider.AUTHORITY);
        ShadowBinder.setCallingUid(UID);
        try {
            assertThrows(FileNotFoundException.class, () -> provider.openFile(uri, "w"));
            try (ParcelFileDescriptor fd = provider.openFile(uri, "r");
                 InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                assertTrue(in.read() == '{');
            }
            assertEquals(0, app.getCacheDir().list((dir, name) -> name.startsWith("analysis-")).length);
            assertThrows(FileNotFoundException.class, () -> provider.openFile(uri, "r"));
        } finally {
            ShadowBinder.setCallingUid(android.os.Process.myUid());
        }
    }

    @Test
    public void ambiguousHandlersCannotReceive() throws Exception {
        install(1, signer);
        ActivityInfo extra = pm.addActivityIfNotPresent(new android.content.ComponentName(PKG, PKG + ".Another"));
        extra.exported = true;
        IntentFilter filter = new IntentFilter(PluginRegistry.ACTION);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addDataType(PluginRegistry.MIME);
        pm.addIntentFilterForActivity(new android.content.ComponentName(PKG, extra.name), filter);
        assertNull(registry.inspect(PKG).component);
    }

    @Test
    public void signerChangedAfterConsentCannotRead() throws Exception {
        PluginRegistry.Plugin p = approve();
        Uri uri = AnalysisProvider.prepare(app, registry, p, sample()).getData();
        pm.removeActivity(p.component);
        install(1, new Signature(new byte[]{6, 7, 8}));
        assertFalse(registry.inspect(PKG).verified);
        assertThrows(FileNotFoundException.class, () -> AnalysisProvider.consume(app, uri, "r", UID));
    }

    @Test
    @Config(sdk = 27)
    public void legacySigningApiRequiresExactlyOneCurrentSigner() {
        PackageInfo info = new PackageInfo();
        assertNull(PluginRegistry.signer(info));
        info.signatures = new Signature[]{signer};
        assertEquals(pin, PluginRegistry.signer(info));
        info.signatures = new Signature[]{signer, signer};
        assertNull(PluginRegistry.signer(info));
    }
}
