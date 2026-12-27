// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.servermanager;

import static org.junit.Assert.*;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.RemoteException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import io.github.muntashirakon.AppManager.PrivilegePolicy;
import io.github.muntashirakon.AppManager.adb.AdbConnectionManager;
import io.github.muntashirakon.AppManager.adb.AdbPairingService;
import io.github.muntashirakon.AppManager.adb.AdbUtils;
import io.github.muntashirakon.AppManager.compat.ProcessCompat;
import io.github.muntashirakon.AppManager.dex.DexClasses;
import io.github.muntashirakon.AppManager.ipc.AMService;
import io.github.muntashirakon.AppManager.ipc.LocalServices;
import io.github.muntashirakon.AppManager.ipc.RootServiceManager;
import io.github.muntashirakon.AppManager.runner.Runner;
import io.github.muntashirakon.AppManager.runner.RunnerUtils;
import io.github.muntashirakon.AppManager.settings.Ops;
import io.github.muntashirakon.AppManager.utils.AppPref;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class NonprivilegedTest {
    private final Context context = RuntimeEnvironment.getApplication();

    @Test
    public void inspectApkAndDecompileLocally() throws Exception {
        assertEquals(Ops.STATUS_SUCCESS, Ops.init(context, false));
        File apk = new File(Objects.requireNonNull(getClass().getResource(
                "/oandbackups/ademar.textlauncher/base.apk")).toURI());
        try (DexClasses dex = new DexClasses(apk, -1)) {
            String name = "ademar.textlauncher.Activity";
            assertTrue(dex.getClassNames().contains(name));
            assertTrue(dex.getClassContents(name).contains("Lademar/textlauncher/Activity;"));
            assertTrue(dex.getJavaCode(name).contains("class Activity"));
        }
        assertFalse(LocalServices.alive());
        assertEquals(Process.myUid(), Ops.getWorkingUid());
    }

    @Test
    public void normalAndForcedStartupDiscardStaleModes() {
        assertFalse(PrivilegePolicy.allowed());
        for (String mode : new String[]{Ops.MODE_ROOT, Ops.MODE_AUTO, Ops.MODE_ADB_WIFI,
                Ops.MODE_ADB_OVER_TCP, "adb", "unknown", Ops.MODE_NO_ROOT}) {
            for (boolean force : new boolean[]{false, true}) {
                AppPref.set(AppPref.PrefKey.PREF_MODE_OF_OPS_STR, mode);
                assertEquals(Ops.MODE_NO_ROOT, Ops.getMode());
                assertEquals(Ops.STATUS_SUCCESS, Ops.init(context, force));
                assertEquals(Ops.MODE_NO_ROOT, AppPref.getString(AppPref.PrefKey.PREF_MODE_OF_OPS_STR));
                assertEquals(Process.myUid(), Ops.getWorkingUidOrRoot());
                assertFalse(Ops.isDirectRoot() || Ops.isSystem() || Ops.isAdb());
            }
        }
    }

    @Test
    public void onlyLocalModeAndOwnUidAreAccepted() {
        Ops.setMode(Ops.MODE_NO_ROOT);
        for (String mode : new String[]{Ops.MODE_ROOT, Ops.MODE_AUTO, Ops.MODE_ADB_WIFI, Ops.MODE_ADB_OVER_TCP}) {
            assertThrows(SecurityException.class, () -> Ops.setMode(mode));
            assertEquals(Ops.MODE_NO_ROOT, AppPref.getString(AppPref.PrefKey.PREF_MODE_OF_OPS_STR));
        }
        for (int uid : new int[]{0, 1000, 2000}) {
            Ops.setWorkingUid(uid);
            assertEquals(Process.myUid(), Ops.getWorkingUid());
        }
        assertFalse(Ops.hasRoot());
        assertFalse(RunnerUtils.isRootAvailable());
    }

    @Test
    public void adbCannotDiscoverPairOrConnect() {
        assertEquals(Ops.STATUS_FAILURE, Ops.connectAdb(context, 5555, Ops.STATUS_SUCCESS));
        assertEquals(Ops.STATUS_FAILURE, Ops.autoConnectWirelessDebugging(context));
        assertEquals(Ops.STATUS_FAILURE, Ops.pairAdb(context));
        assertFalse(AdbUtils.enableWirelessDebugging(context));
        assertFalse(AdbUtils.startAdb(5555));
        assertFalse(AdbUtils.stopAdb());
        assertThrows(SecurityException.class, AdbConnectionManager::getInstance);
        assertThrows(SecurityException.class, AdbConnectionManager::new);
    }

    @Test
    public void directServiceStartsAreNotSticky() {
        AdbPairingService pairing = Robolectric.setupService(AdbPairingService.class);
        assertEquals(Service.START_NOT_STICKY, pairing.onStartCommand(
                new Intent(AdbPairingService.ACTION_START_SEARCHING), 0, 1));
        assertNull(AdbConnectionManager.getPairingSession());
        WifiWaitService wifi = Robolectric.setupService(WifiWaitService.class);
        assertEquals(Service.START_NOT_STICKY, wifi.onStartCommand(new Intent(), 0, 1));
        assertFalse(LocalServices.alive());
    }

    @Test
    public void manifestRejectsServerBroadcastsAndPrivilegedGrants() throws Exception {
        PackageManager pm = context.getPackageManager();
        ActivityInfo receiver = pm.getReceiverInfo(new ComponentName(context, ServerStatusChangeReceiver.class),
                PackageManager.MATCH_DISABLED_COMPONENTS);
        assertFalse(receiver.enabled);
        assertFalse(receiver.exported);
        List<String> permissions = Arrays.asList(pm.getPackageInfo(context.getPackageName(),
                PackageManager.GET_PERMISSIONS).requestedPermissions);
        assertFalse(permissions.contains("android.permission.WRITE_SECURE_SETTINGS"));
        assertFalse(permissions.contains("android.permission.GRANT_RUNTIME_PERMISSIONS"));
        assertFalse(permissions.contains("com.termux.permission.RUN_COMMAND"));
    }

    @Test
    public void serverCannotBePreparedStartedOrReconnected() {
        assertFalse(LocalServer.alive(context));
        assertThrows(SecurityException.class, () -> ServerConfig.init(context));
        assertThrows(SecurityException.class, ServerConfig::getServerRunnerCommand);
        assertThrows(SecurityException.class, ServerConfig::getLocalToken);
        assertThrows(SecurityException.class, () -> LocalServerManager.getInstance(context));
        assertThrows(SecurityException.class, LocalServer::getInstance);
        assertThrows(SecurityException.class, LocalServer::restart);
    }

    @Test
    public void localUtilitiesAreAllowedButGenericLaunchersAreRejected() {
        assertTrue(PrivilegePolicy.permitsCommand(new String[]{"stat", "/data"}));
        assertTrue(PrivilegePolicy.permitsCommand("cmd package dump com.example | grep codePath"));
        assertFalse(PrivilegePolicy.permitsCommand("pm dump com.example; sh | grep codePath"));
        assertFalse(PrivilegePolicy.permitsCommand(new String[]{"su"}));
        assertFalse(PrivilegePolicy.permitsCommand(new String[]{"adb"}));
        assertEquals(126, Runner.runCommand(new String[]{"sh", "-i"}).getExitCode());
        assertEquals(126, Runner.runCommand("unrecognized-command").getExitCode());
        assertThrows(IOException.class, () -> ProcessCompat.exec(new String[]{"sh", "-i"}));
    }

    @Test
    public void privilegedBindersAreUnavailable() {
        assertThrows(SecurityException.class, RootServiceManager::getInstance);
        assertThrows(SecurityException.class, AMService::new);
        assertThrows(RemoteException.class, LocalServices::bindServicesIfNotAlready);
        assertThrows(RemoteException.class, LocalServices::getAmService);
        assertThrows(RemoteException.class, LocalServices::getFileSystemManager);
        assertFalse(LocalServices.alive());
    }
}
