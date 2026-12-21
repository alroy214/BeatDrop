# Permanent BeatDrop Preview signing

A successful push to this repository's `main` branch builds a separate unsigned Preview and verifies it after the standard Android checks. The isolated signer reads only that run attempt's digest-checked APK. Pull requests, forks, and manual dispatches never enter the credential-bearing job.

Configure only the `beatdrop-preview-signing` GitHub environment, restricted to the exact `main` branch, without a wait timer or per-build review. Set environment secrets `BEATDROP_PREVIEW_KEYSTORE_B64` (base64 of the owner's PKCS#12 file) and `BEATDROP_PREVIEW_KEYSTORE_PASSWORD`. The `beatdrop-preview` alias and public certificate fingerprint are pinned in source. Keep an independent owner-controlled recovery backup of the private material; never put it in source or build outputs.

The output is a single verified `BeatDrop.Preview.<run-number>.apk` inside the signed workflow artifact. The artifact is not a public GitHub Release and does not change Stable or the in-app update feed. This key starts the permanent Preview signing lineage. It cannot upgrade older disposable-CI-signed builds in place; future successful main runs keep the same Preview package and public certificate and increase the version code. Rerunning one source run retains its original version code and is not an update. Never regenerate the key to address a build failure.
