# Boss AM external analysis protocol v1

## Status and trust

Boss AM Dev is the sender (`com.boss.appmanager.dev`). The first intended
recipient is Smali Workspace (`com.smaliworkspace.android`). CP46
(`5acb023b644b24536e61e185f274e33cedeedc33`) identifies source only. No
receiver implementation, signing identity or device interoperability is assumed.
The shipped trust list is empty. A package name, matching manifest or code
revision cannot authorize a plugin.

Before enabling a receiver, authenticate its owner and obtain the current signing
certificate SHA-256 through an independent channel. Compare it to the certificate
reported by Android SDK `apksigner verify --print-certs` on the reviewed APK.
Review the recipient's component, privacy practices and privileges. Add one row
to `app/analysis-signers.txt` per approved app, consisting of its exact package,
one ASCII space and the 64 lowercase hex digits of SHA-256 of the DER certificate.
Rebuild and review the host. No downloaded registry or runtime pin import is
supported. Remove the row and rebuild to withdraw approval. Rotation requires
a new review, new build and explicit opt-in. Never pin a disposable test key.

The main overflow menu opens **Analysis plugin manager**. Discovery includes
the known Workspace package, configured packages and apps matching the v1
action and MIME type. Verification and compatibility are separate. Exactly one
enabled, exported default activity without a caller permission is required,
with integer metadata 1. The app must have a distinct UID, no shared UID, one
package for that UID, and one current signer matching the package pin. API 28+
uses current APK signers, excluding historical certificates. Earlier Android
uses the platform's legacy signature view. Unknown identities fail closed.
Opt-in is local to the package, component and certificate and excluded from
Android backup. A new installation with the same identity can retain that opt-in.
Every transfer still requires the user's confirmation.

## Receiver declaration

Declare one activity in the recipient APK. It runs in the recipient's process
and sandbox. Do not request a shared UID, host service binding or extra file
permissions. Use the default launch mode and no additional intent schemes.

```xml
<activity android:name=".ReceiveSmaliActivity" android:exported="true">
    <intent-filter>
        <action android:name="com.boss.appmanager.analysis.ANALYZE_SMALI" />
        <category android:name="android.intent.category.DEFAULT" />
        <data android:mimeType="application/vnd.boss.smali+json" />
    </intent-filter>
    <meta-data android:name="com.boss.appmanager.analysis.VERSION" android:value="1" />
</activity>
```

The recipient should declare package visibility for `com.boss.appmanager.dev`
in its queries block to verify the provider. The sender uses the platform
package manager and an explicit ComponentName. It never loads plugin code.

## Request and lifetime

1. In the APK scanner choose **Analyze Smali externally…**, then a class. In the
   Smali editor use the same command to send a snapshot of the whole buffer,
   including edits. Select an enabled recipient. Confirm **Send class** after
   checking the package and class. Cancellation creates no grant.
2. The host rechecks trust and sends the above action and MIME type. Intent data
   and the sole ClipData item contain the same URI,
   `content://com.boss.appmanager.dev.analysis/v1/<random-UUID>`. The only grant
   flag is `FLAG_GRANT_READ_URI_PERMISSION`. No extras, filesystem paths, source
   APK grants, callback tokens, or result intents are part of v1.
3. Start reading immediately on a background thread while the receiving activity
   is alive. Open exactly once with `ContentResolver.openInputStream(uri)`.
   Do not query for a filename, persist, forward or reopen the URI. No write,
   directory, wildcard or prefix access is authorized. The host rechecks the
   Binder UID and current approval. A forwarded grant cannot change the UID.
4. Only one pending transfer exists. Consumption, replacement, disabling,
   failed launch or timeout revokes access. The deadline is 60 seconds of elapsed
   time, including sleep. Timer cleanup can be delayed while suspended. Process
   death loses the in-memory payload. The provider unlinks an empty private
   temporary file before writing and returns a read-only descriptor. Close it
   promptly. Already opened descriptors and copies cannot be recalled.
   If access fails, show an error and require a fresh user-initiated transfer.

## Payload

Read at most 524,288 bytes plus one overflow detection byte. Reject overflow,
invalid UTF-8, malformed JSON, duplicate fields, unknown versions or kinds, and
wrong types. The document is one UTF-8 JSON object.

| Key | Requirement | Meaning |
| --- | --- | --- |
| version | integer 1 | Protocol major version |
| kind | string `smali-class` | Exactly one class |
| className | required string | Dotted binary name, including any dollar signs |
| source | required string | Smali text, up to 262,144 UTF-8 bytes |
| apkPackage | optional string | Scanner package name, at most 255 ASCII letters, digits, dots or underscores |
| apkSha256 | optional string | 64 hex digits from the scanned APK |
| dexEntry | optional string | Simple DEX entry such as `classes2.dex`, 1–128 ASCII letters, digits, underscores or hyphens before `.dex` |
| start, end | optional integer pair | Zero-based UTF-16 offsets into source, end exclusive, equal for a cursor |

The scanner omits the selection. Standalone files may have no APK or DEX
metadata. An APK digest identifies the original scan and does not authenticate
edited text. Require one .class declaration with a descriptor matching className.
The v1 descriptor body is at most 512 UTF-16 units, with slash-separated nonempty
segments of letters, numbers, underscores, hyphens or dollar signs. Reject NUL,
unpaired surrogates, out-of-order or out-of-bounds selections and offsets inside
surrogate pairs. Treat all fields as untrusted data. The host checks the envelope
and declaration, not full Smali syntax.

## Receiver security and evolution

Check the action, MIME type, data and ClipData equality, exact authority,
two path segments, canonical UUID and read-only grant. Reject query strings,
fragments, extra items, write, persistable and prefix grants. Verify that the
provider resolves to the expected host package and an independently trusted
host signing certificate before reading. Do not trust referrer strings or infer
the caller from an extra. The temporary validation certificate is unsuitable
for a permanent host pin. Reject unknown hosts, malformed requests, or missing
access without falling back to arbitrary content providers.

Parse in isolation with bounded resources. Display as text. Never execute input,
load DEX, derive filesystem paths from names, auto-import a workspace, or upload
source. Require separate informed consent for storage or further sharing.
Avoid logging URIs, payloads or selections. No result or acknowledgement is
required. Future APK workspaces and related classes require explicitly negotiated
new versions, different kinds, limits and consent. Never interpret them as v1.

Boss rejects debuggable recipients and requires Smali Workspace version code 2 or newer. Protocol metadata remains integer 1. These checks also apply when a grant is redeemed.
