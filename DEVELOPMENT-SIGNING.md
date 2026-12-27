# Boss AM development signing

Both debug paths use `com.boss.appmanager.dev` and keep debug expiration checks.
Use the owner APK for ongoing development. **Never install the validation APK.**
It has the same package ID and a disposable certificate. Android cannot update
between unrelated signers. This ID does not migrate the earlier debug app's data.
Backups and saved APKs use the `com.boss.appmanager.dev` child of the selected
volume or SAF tree. Select a parent folder, not the child. Private links use
`com.boss.appmanager.dev://` in place of the upstream scheme.

Use a trusted Linux workstation with JDK 21, Python 3.9+, the project Android SDK
and Build Tools 36.1.0. Set JAVA_HOME and ANDROID_HOME. Review the checkout and
signing script before use. Gradle produces unsigned APKs. Keep the signing key
offline on a separate trusted machine or account inaccessible to Gradle and CI.
Transfer the reviewed script and unsigned APK there, retaining their relative
paths. Verify the unsigned APK checksum against your trusted build before signing.
Do not use shell tracing, terminal recording, or password arguments.

## One-time owner setup

On the private signing machine, outside the repository, use a dedicated persistent
PKCS12 key (alias `boss-dev`, same key and store password). To create one locally
if none exists, use these interactive commands. Do not overwrite an existing key.

```sh
umask 077
mkdir -p "$HOME/.config/boss-am"
cd "$HOME/.config/boss-am"
keytool -genkeypair -keystore development.p12 -storetype PKCS12 -alias boss-dev -keyalg RSA -keysize 3072 -validity 10000
chmod 600 development.p12
keytool -list -v -keystore development.p12 -alias boss-dev
```

Record the public certificate SHA-256 fingerprint in `certificate.sha256` alongside
the keystore (hex only, optional colons). Verify it independently against your
owner record. Back up the key and fingerprint securely and store the password
separately. Never send the keystore or password to chat, source control, or CI.
The signer rejects the upstream public development certificate and old cloud debug
certificate. Use a fresh owner key even if another key would pass the pin check.

## Owner build

From the checkout root on the build machine, run
`./gradlew :app:assembleDebug -PbossValidation=false`.
The unsigned input is `app/build/outputs/apk/debug/app-debug-unsigned.apk`.
On the signing machine run `python3 scripts/sign-development.py owner` from
the matching directory root. Enter the password at the hidden prompt. Compare
the printed public certificate fingerprint with the saved pin. The verified
output is `app/build/outputs/apk/signed/boss-am-owner-dev.apk` (Boss AM Dev,
version suffix -DEV). Reuse the key for every update. This is a debuggable
development artifact. No release signing is configured.

## Disposable validation

```sh
./gradlew test :app:assembleDebug -PbossValidation=true
python3 scripts/sign-development.py validation
```

This creates `app/build/outputs/apk/signed/boss-am-validation-only.apk`
(Boss AM Validation, version suffix -VALIDATION). A fresh temporary keystore
outside the checkout is removed on normal exit. Checksums vary between runs.
The two modes share the unsigned input filename. Rebuild when switching modes.
The signer rejects a mode mismatch. Only use output from a successful invocation.
