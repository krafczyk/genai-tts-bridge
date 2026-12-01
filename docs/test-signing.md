# Test APK signing and updates

Starting with 0.2.2, trusted **push-to-main** Actions builds use one dedicated
private test-signing key. Install later main APKs over that build with Android's
package installer or `adb install -r`. The application ID must remain unchanged,
the certificate must match, and update version codes must increase. These remain
debuggable experimental APKs, not production/release-signed builds.

## One-time migration

The previous Actions runner generated a new Android debug key for each build.
Public signer SHA-256 fingerprints recovered from published APKs confirm this:

| APK | Certificate SHA-256 |
| --- | --- |
| 0.2.0 / code 10 | `7490424cfb20a764dce9475a156bcc94cbc3e00691a98504f55ff3949ed9549e` |
| 0.2.1 / code 11 | `0b9b2954726790a81ee4ec1396e0c0f45800fed3e95db1e5d4659af8ebb69551` |
| Persistent test signer, 0.2.2 onward | `b4d646ae92a457751d5cb099a34f5da6ab9974c930d0ca22c3ab00319a9fcc97` |

An existing 0.2.0/0.2.1 installation cannot update to the new signer. Export any
explicit feasibility captures you want to retain, note the selected default voice,
uninstall the old bridge, then install the new main APK and reselect it in Android
and @Voice. Uninstall removes this app's local state/captures; Google owns the
separate voice models. This is a one-time signer migration, not a step for every
future main build. Installation/update on the owner's phone still needs verification.

## Private key and local builds

The maintainer's persistent local copy is `.signing/test.keystore`, excluded by
`.gitignore`, inside a private directory. Back it up securely outside the worktree
before deleting/moving that checkout. Do not regenerate or replace it to fix a
build: a new key breaks update continuity. GitHub secrets cannot be downloaded
as a backup. Never commit the key, paste its Base64, or include it in artifacts.

Gradle automatically uses that file if present. Alternatively set
`GENAI_TTS_DEBUG_KEYSTORE` to an absolute path to a copy of the **same** key; an
explicit nonexistent path fails. The dedicated alias is `genai-tts-bridge-test`,
with the conventional test-store/key password `android`. That password is not a
production credential; protect the private key itself. A clone without the key
uses its ordinary Android debug key and cannot replace published installations.

Inspect only public certificate metadata:

```bash
"$ANDROID_HOME/build-tools/34.0.0/apksigner" verify --print-certs \
  /tmp/opencode/genai-tts-bridge/build/app/outputs/apk/debug/app-debug.apk
```

Compare the certificate SHA-256 digest with the persistent fingerprint above.
APK file digests change per build and are not signer fingerprints.

## GitHub Actions

The approved repository secret `GENAI_TTS_DEBUG_KEYSTORE_BASE64` contains Base64
of the same private keystore. The workflow builds/tests/lints first, then only for
a push to `refs/heads/main` decodes the key into a permission-restricted runner-temp
file, re-signs the APK, verifies the exact public fingerprint, and deletes the key.
Gradle does not receive the secret. Missing/invalid/wrong-key secrets fail the main
build instead of publishing a silently incompatible ephemeral APK.

The main artifact remains **debug-apk-and-reports**, containing the APK at
`outputs/apk/debug/app-debug.apk`. PR and other-branch builds receive no signing
secret and upload **ephemeral-debug-apk-and-reports**; those APKs are useful for
isolated tests, not in-place updates to the persistent main installation.

If provisioning the secret again is necessary, pipe Base64 directly to
`gh secret set GENAI_TTS_DEBUG_KEYSTORE_BASE64 --repo krafczyk/genai-tts-bridge` on
stdin using the protected original key. Do not print it, put it in command-line
arguments, or change the workflow fingerprint to accommodate a replacement key.
