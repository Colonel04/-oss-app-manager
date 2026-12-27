// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager;

import static org.junit.Assert.*;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.File;

import io.github.muntashirakon.AppManager.details.AppDetailsActivity;
import io.github.muntashirakon.AppManager.editor.CodeEditorActivity;
import io.github.muntashirakon.AppManager.fm.FmActivity;
import io.github.muntashirakon.AppManager.fm.FmProvider;
import io.github.muntashirakon.AppManager.intercept.ActivityInterceptor;
import io.github.muntashirakon.AppManager.logcat.RecordingWidgetProvider;
import io.github.muntashirakon.AppManager.self.SelfUriManager;
import io.github.muntashirakon.AppManager.server.common.ServerActions;
import io.github.muntashirakon.AppManager.settings.Prefs;

@RunWith(RobolectricTestRunner.class)
public class DevelopmentIdentityTest {
    private static final String ID = "com.boss.appmanager.dev";
    private final Context context = RuntimeEnvironment.getApplication();

    @Rule
    public final TemporaryFolder volume = new TemporaryFolder();

    @Test
    public void manifestAndFileProviderBelongToDevelopmentPackage() {
        assertEquals(ID, BuildConfig.APPLICATION_ID);
        assertEquals(ID, context.getPackageName());
        assertEquals(ID + ".file", FmProvider.AUTHORITY);
        assertEquals(ID, context.getPackageManager().resolveContentProvider(ID + ".file", 0).packageName);
        assertFalse(PrivilegePolicy.allowed());
    }

    @Test
    public void aliasesUseJavaClassNamesWithinDevelopmentPackage() throws Exception {
        for (String alias : new String[]{AppDetailsActivity.ALIAS_APP_INFO, CodeEditorActivity.ALIAS_EDITOR,
                FmActivity.LAUNCHER_ALIAS, ActivityInterceptor.ALIAS_BROWSER}) {
            assertEquals(ID, context.getPackageManager().getActivityInfo(new ComponentName(ID, alias),
                    PackageManager.MATCH_DISABLED_COMPONENTS).packageName);
        }
    }

    @Test
    public void linksAndActionsDoNotTargetOtherInstallations() {
        assertEquals(ID, ServerActions.PACKAGE_NAME);
        assertEquals(ID + ".widget", RecordingWidgetProvider.URI_SCHEME);
        assertEquals(ID + ".action.RECORD_OR_STOP", RecordingWidgetProvider.ACTION_RECORD_OR_STOP);
        String details = "://details?id=com.example.app&user=0";
        assertNotNull(SelfUriManager.getUserPackagePairFromUri(Uri.parse(ID + details)));
        assertNull(SelfUriManager.getUserPackagePairFromUri(Uri.parse("app-manager" + details)));
        assertNull(SelfUriManager.getUserPackagePairFromUri(Uri.parse("com.boss.appmanager.debug" + details)));
    }

    @Test
    public void backupRootExcludesEarlierInstallations() throws Exception {
        for (String legacy : new String[]{"AppManager", "com.boss.appmanager", "com.boss.appmanager.debug"}) {
            volume.newFolder(legacy);
        }
        Prefs.Storage.setVolumePath(volume.getRoot().toURI().toString());
        assertFalse(Prefs.BackupRestore.backupDirectoryExists());
        assertEquals(new File(volume.getRoot(), ID).getCanonicalPath(),
                new File(Prefs.Storage.getAppManagerDirectory().getFilePath()).getCanonicalPath());
        assertTrue(Prefs.BackupRestore.backupDirectoryExists());
    }
}
