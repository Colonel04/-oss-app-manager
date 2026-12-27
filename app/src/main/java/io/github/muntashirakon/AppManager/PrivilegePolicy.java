// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager;

/** Fixed for every development variant. No preference, intent or runtime override. */
public final class PrivilegePolicy {
    private PrivilegePolicy() {
    }

    public static boolean allowed() {
        return false;
    }

    // A non-root shell can still invoke a privilege broker. Only permit the
    // app's fixed utilities and reject scripts, interpreters and stdin jobs.
    public static boolean permitsCommand(String[] argv) {
        if (allowed()) return true;
        if (argv.length == 0) return false;
        switch (argv[0]) {
            case "restorecon":
            case "chown":
            case "chmod":
            case "mkdir":
            case "stat":
            case "kill":
            case "getprop":
            case "dmesg":
            case "dumpsys":
                return true;
            case "sqlite3":
                return argv.length == 3 && argv[1].startsWith("/") && "vacuum".equals(argv[2]);
            default:
                return false;
        }
    }

    public static boolean permitsCommand(String command) {
        return allowed() || "getenforce".equals(command)
                || command.matches("(?:cmd package|pm) dump [a-zA-Z0-9_.]+ \\| grep codePath");
    }

    public static void requireAllowed() {
        if (!allowed()) {
            throw new SecurityException("Privileged operation disabled in this build");
        }
    }
}
