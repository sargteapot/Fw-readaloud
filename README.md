# FW Read Aloud

A small Android text reader. Open it, type or paste a passage, and press **Read**.

- Pause, resume, stop, and restart from the beginning.
- Saved local draft; clear it with confirmation. Accept shared plain text from other apps.
- Long passages are split at sentence or word boundaries without losing characters.
- Foreground playback service and media notification for background and screen-off listening.
- Pause on audio focus loss (including interruptions) and unplugged wired headphones. Resume is manual.
- Uses the phone's configured text-to-speech engine, with a shortcut to Android voice settings. Language support, voice quality and offline availability depend on the engine and downloaded voices. Some engines can only resume at the start of the current short passage.
- Automatic daily update check, plus **Options → Check for updates**. Checks the signed FW catalogue, freshness, release URL, APK checksum, package, newer version and permanent signer before opening Android's installer. No silent installation.
- No account, ads or FW text-upload endpoint. The selected speech engine may use its own network service. Drafts stay in private app preferences; Android cloud backup is disabled. Removing the app deletes its draft.

Android 8 or newer; target SDK 35. Native Java with system UI and speech APIs; no app runtime dependencies.

## Signing setup and backup from Termux

Run this in Termux (the final chat command is pinned to its reviewed source revision):

```bash
pkg install -y -o Dpkg::Options::=--force-confold curl && curl -fsSL https://raw.githubusercontent.com/sargteapot/Fw-readaloud/main/tools/setup-termux.sh -o "$TMPDIR/fw-readaloud-setup.sh" && bash "$TMPDIR/fw-readaloud-setup.sh"
```

If already signed into GitHub CLI, there is no additional sign-in. Otherwise paste a GitHub personal access token once at the hidden prompt in Termux. Do not paste tokens in chat. A classic token needs `repo` and `workflow`; a fine-grained token needs this repository's Contents, Actions, Secrets and Variables read/write access plus repository metadata.

The script installs its tools, generates or reuses the dedicated permanent PKCS12 signing identity, stores the GitHub Actions secrets, publishes the public certificate pin and saves a verified backup of the existing local signing credentials. It does not download APKs or launch an installer. Installation is manual through FW Hub or the release page. The token is held only for the script process when entered at its prompt.

Private key and password backups are kept under `~/.fw-signing/readaloud/` with private filesystem permissions. Back that folder up to private storage. Never commit or share it. Later runs reuse this identity. On another phone, if valid GitHub signing secrets already exist, the script reuses them in CI without attempting to download or replace private keys: GitHub secrets are intentionally unreadable. Partial or conflicting identities stop for recovery.

Signing setup has been activated and the first signed release has been published. The normal FW Hub publisher discovers eligible signed releases. A signer pin and a matching verified signed APK are required for catalogue eligibility.


### Save the existing signing keys only

The original signing files are saved under `~/.fw-signing/readaloud/`. To export a backup without GitHub sign-in, a build, an APK download or an installer launch:

```bash
curl -fsSL https://raw.githubusercontent.com/sargteapot/Fw-readaloud/main/tools/save-signing-backup.py -o "$TMPDIR/fw-readaloud-backup.py" && python3 "$TMPDIR/fw-readaloud-backup.py"
```

The helper verifies the key password and saved certificate fingerprint, then saves `FW-ReadAloud-Signing-Backup.zip` in Android Downloads when available. It requests storage access if needed and falls back to `~/FW-ReadAloud/` if Downloads is unavailable. Existing backups and original keys are preserved. The ZIP contains the private signing key and its password together for recovery; keep the archive private. No replacement key is generated, no private credentials are printed, and nothing is uploaded. GitHub secrets cannot be exported if no original local key exists.

## Build and release

JDK 17, Gradle 8.9, Android SDK/build tools 35. GitHub Actions runs unit tests, Android lint, script checks and an APK build. Before signing setup, only verification runs. After setup, successful pushes to `main` and manual workflow runs build and publish permanent signed alpha APKs. Pull requests never receive signing secrets.

Signing configuration:

| Setting | Purpose |
| --- | --- |
| `FW_READALOUD_KEYSTORE_B64` secret | Dedicated PKCS12 signing key, alias `readaloud` |
| `FW_READALOUD_STORE_PASSWORD` secret | Generated private key/store password |
| `FW_READALOUD_SIGNER_SHA256` variable | Public certificate fingerprint and updater pin |

Version code is the monotonically increasing workflow run number. Version name is `0.1.(run_number - 1)-alpha`. Releases contain one APK, `FW-ReadAloud-CODE.apk`, and its SHA-256 file; published tags are not replaced on a rerun. The workflow verifies certificate pin, package identity, version and non-debuggable status before publishing. The owner has requested this automatic signed release setup.

Local development:

```bash
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Debug builds have no permanent updater pin and are for development only. Never distribute debug APKs as FW releases. Release compilation accepts `-PfwBuild=CODE -PfwVersion=VERSION -PfwSigner=PUBLIC_SHA256`. Signing material is supplied only to the signing step and removed from the runner afterwards.

## Verification limits

The first permanent signed release requires the owner's Termux signing setup. Actual voice output, Bluetooth/headset interruption handling, screen-off playback, Android installation and the complete update cycle require a real phone check. A paused reader stops its foreground session after 5 minutes. Swiping the task away stops playback. Rotating the screen preserves the draft and reconnects to the same service.
