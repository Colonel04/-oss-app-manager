#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Sign a locally built unsigned Boss AM development APK outside Gradle."""
import argparse
import getpass
import hashlib
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import warnings
import zipfile

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "app/build/outputs/apk/debug"
PACKAGE = "com.boss.appmanager.dev"
# Public fingerprints only. Never use the upstream key or the old cloud debug key.
BLOCKED = {
    "9b11af48e91ec12ceb9eb51fb0acbb69bce0fa77e13fcebff855c32af5ef7c4b",
    "27df77fcd55b7da09d6a80c19fc86ca1c238319fad98c44422cb1b2d4de135f1",
}


def require(condition, reason):
    if not condition:
        raise SystemExit(reason)


def run(*args, data=b""):
    p = subprocess.run(args, input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    require(p.returncode == 0, f"{Path(args[0]).name} failed. Check tools, input and credentials.")
    return p.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["validation", "owner"])
    args = parser.parse_args()
    os.umask(0o077)
    validation = args.mode == "validation"
    marker = "VALIDATION" if validation else "DEV"
    label = "validation-only" if validation else "owner-dev"
    sdk = Path(os.environ["ANDROID_HOME"]) / "build-tools/36.1.0"
    signer = sdk / "apksigner"
    keytool = Path(os.environ["JAVA_HOME"]) / "bin/keytool"
    src = OUTPUT / "app-debug-unsigned.apk"
    require(src.is_file(), "Build the unsigned debug APK first.")
    dest = OUTPUT.parent / "signed" / f"boss-am-{label}.apk"
    dest.parent.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="boss-sign-") as temp:
        work = Path(temp).resolve()
        require(ROOT not in work.parents and work != ROOT, "Use a temporary directory outside the checkout.")
        apk = work / "unsigned.apk"
        shutil.copyfile(src, apk)
        info = run(sdk / "aapt", "dump", "badging", apk).decode()
        require(info.startswith(f"package: name='{PACKAGE}' ") and
                re.search(r"versionName='[^']+-" + marker + "'", info.splitlines()[0]),
                "Wrong identity or build mode. Rebuild with the documented Gradle command.")
        with zipfile.ZipFile(apk) as archive:
            names = archive.namelist()
            require(not any(Path(n).name in {"am.jar", "main.jar", "librun_server.so"} for n in names),
                    "Privileged payload found.")
            require({n.split('/')[1] for n in names if n.startswith('lib/') and n.endswith('/libam.so')}
                    == {"arm64-v8a", "armeabi-v7a", "x86", "x86_64"}, "Expected universal APK.")
        run(sdk / "zipalign", "-c", "4", apk)
        if validation:
            store = work / "temporary.p12"
            alias = "validation-only"
            password = (secrets.token_hex(32) + "\n").encode()
            run(keytool, "-genkeypair", "-storetype", "PKCS12", "-keystore", store,
                "-alias", alias, "-keyalg", "RSA", "-keysize", "3072", "-validity", "7",
                "-dname", "CN=Boss AM Temporary Validation", data=password * 2)
        else:
            require(sys.stdin.isatty(), "Owner signing requires a private interactive terminal.")
            config = Path.home() / ".config/boss-am"
            store = (config / "development.p12").resolve()
            require(store.is_file() and ROOT not in store.parents and store.stat().st_mode & 0o077 == 0,
                    "Use an external owner-only development.p12 (chmod 600).")
            alias = "boss-dev"
            pin = (config / "certificate.sha256").read_text().strip().lower().replace(":", "")
            require(re.fullmatch("[0-9a-f]{64}", pin) and pin not in BLOCKED, "Invalid owner certificate pin.")
            warnings.simplefilter("error", getpass.GetPassWarning)
            password = (getpass.getpass("Owner keystore password: ") + "\n").encode()
        cert = run(keytool, "-exportcert", "-storetype", "PKCS12", "-keystore", store,
                   "-alias", alias, data=password)
        digest = hashlib.sha256(cert).hexdigest()
        require(digest not in BLOCKED and (validation or digest == pin), "Certificate rejected.")
        signed = work / "signed.apk"
        run(signer, "sign", "--ks", store, "--ks-type", "PKCS12", "--ks-key-alias", alias,
            "--ks-pass", "stdin", "--key-pass", "stdin", "--v4-signing-enabled", "false",
            "--out", signed, apk, data=password * 2)
        result = run(signer, "verify", "--print-certs", signed).decode()
        require(re.findall(r"Signer #\d+ certificate SHA-256 digest: (\w+)", result) == [digest],
                "Unexpected signing certificate.")
        with tempfile.NamedTemporaryFile(dir=dest.parent, delete=False) as out:
            with signed.open("rb") as f:
                shutil.copyfileobj(f, out)
        os.replace(out.name, dest)
        print(dest)
        print("Certificate SHA-256", digest)
        print("APK SHA-256", hashlib.sha256(dest.read_bytes()).hexdigest())


if __name__ == "__main__":
    try:
        main()
    except (OSError, KeyError, getpass.GetPassWarning, zipfile.BadZipFile):
        sys.exit("Check JAVA_HOME, ANDROID_HOME, input files, permissions and terminal.")
