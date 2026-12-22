# Permanent BeatDrop Preview signing

A successful push to this repository's `main` branch builds a separate unsigned Preview and verifies it after the standard Android checks. The isolated signer reads only that run attempt's digest-checked APK. Pull requests, forks, and manual dispatches never enter the credential-bearing job.

Configure only the `beatdrop-preview-signing` GitHub environment, restricted to the exact `main` branch, without a wait timer or per-build review. Set environment secrets `BEATDROP_PREVIEW_KEYSTORE_B64` (base64 of the owner's PKCS#12 file) and `BEATDROP_PREVIEW_KEYSTORE_PASSWORD`. The `beatdrop-preview` alias and public certificate fingerprint are pinned in source. Keep an independent owner-controlled recovery backup of the private material; never put it in source or build outputs.

The output is a single verified `BeatDrop.Preview.<run-number>.apk` inside the signed workflow artifact. The artifact is not a public GitHub Release and does not change Stable or the in-app update feed. This key starts the permanent Preview signing lineage. It cannot upgrade older disposable-CI-signed builds in place; future successful main runs keep the same Preview package and public certificate and increase the version code. Rerunning one source run retains its original version code and is not an update. Never regenerate the key to address a build failure.

## Public Preview update assets

Only after an official Preview release has separately been approved, take the exact signed main artifact for run `N`. Verify the APK with the existing signer checks: exactly one official certificate matching the pinned Preview certificate, verified APK Signature Scheme v2, package `com.alroy.beatdrop.preview`, version code `100000 + N`, and version name `0.1.0-preview-N`. Never substitute the ordinary CI candidate.

In a private working directory containing the exact signed APK, generate its checksum:

```sh
sha256sum BeatDrop.Preview.N.apk > SHA256SUMS
```

Replace `N` with the actual run number. Attach both `BeatDrop.Preview.N.apk` and `SHA256SUMS` to the public, non-draft GitHub **prerelease** tagged `preview-N`. The checksum file must contain only the single SHA-256 row for that APK. Verify the public asset download and digest before reporting the update available. Stable publication and this repository's protected signing workflow remain unchanged.

The in-app updater is visible only in the GitHub Preview package. It queries public BeatDrop GitHub Releases after an explicit Check updates tap, chooses the greatest valid Preview run, and requires its exact APK and checksum assets. An empty or incomplete public feed is an error, not a current-version claim. It downloads only after the user's explicit action and uses bounded HTTPS downloads with an allowlist of GitHub release hosts. Downloads require the declared size, SHA-256, exact package and strictly newer version, and the pinned certificate on both installed and downloaded APKs. The app presents Android's installer rather than attempting silent installation. Cancel removes the incomplete private cached APK; leaving the Settings view cancels the active operation. The Stable APK receives no updater network/install permissions or updater provider.

## Installed updater acceptance

The existing official Preview 397 does not contain an in-app updater. Install the first approved signed build containing the feature over 397 manually. Then publish a newer same-signer Preview with its checksum and verify the following on a real phone or tablet via the in-app updater:

- Check reports the actual newer public Preview version; an absent or invalid checksum refuses the update.
- Download shows visible progress. Cancellation stops the request and leaves the current installation unchanged; Retry remains available.
- Installation is explicitly confirmed using Android's installer. The actual package and version advance and the existing data, Settings and marked video state survive.
- A disposable CI signer, a wrong package/version, a downgrade, or a corrupted asset does not reach the installer.

A signed Actions artifact, an emulator UI check, or a public release by itself is not proof of an installed server upgrade. There is no silent installation, Stable release, or external camera/service integration in this updater.
