# Official Android signing and release protocol
Tracks [BeatDrop issue #7](https://github.com/alroy214/BeatDrop/issues/7). This document does not enable a signer or publishing.

## One signer, separate channels and applications
- Select the existing official distribution signing identity by checking the public signing certificate SHA-256 against an already distributed, known official Pointify APK. Verify any other existing official channel before deciding to migrate it. Do not use CI debug certificates as pins.
- Keep the private key in one centrally managed signing boundary. Do not copy credentials into repositories, build jobs, or PRs. Give only an approved signing job access, preserve human review and restrict each caller to its explicit repository, package and channel. Reusing the key does not mean sharing Android application IDs or update feeds.
- A Store-managed app signing key is separate from the upload key. Do not assume a store-installed build can update from a GitHub APK unless their distribution certificate/lineage matches. A certificate mismatch is a stop, not a prompt to uninstall or wipe data.

## Build → verify → sign → publish
1. Run regular CI against the exact candidate commit without signing credentials. Require successful checks and the expected workflow, attempt, artifact archive digest and packaged APK checksum.
2. Dispatch only from a reviewed, trusted publisher definition, not from a PR branch or fork. Require an immutable source SHA and a protected job approval. Recheck the candidate's current head and allowed source after the approval; reject stale or superseded candidates.
3. Confirm the channel's explicit package and version; the version code must exceed all previously released builds for that package/channel. Serialize publication per channel and recheck immediately before publishing. Never treat a filename as identity.
4. Sign the verified candidate without changing its application ID. Run Android signature verification and require exactly one signer with the canonical certificate pin, then independently recheck package/version. Regenerate the final SHA-256 after signing.
5. Publish a direct APK, checksum and exact source/run provenance; use a Prerelease for Preview. Do not change the Stable feed unless explicitly releasing Stable. Re-download the public asset and compare its hash and certificate. Keep previous known-good assets.
6. Before presenting a release as an upgrade, install the previous officially signed APK and verify the candidate installs over it without uninstall and preserves data. For the first official BeatDrop GitHub Preview, document that older differently signed test builds do not belong to its update lineage.

## BeatDrop starting point
The verifier in PR #54 checks artifact integrity and identity but is not a signer. Preview 194, 201 and 206 are debug artifacts with different signer identities; none proves official continuity. Keep them separate from official releases and do not alter the existing updater until its certificate, identity and version checks match this protocol. Follow the protected Pointify workflow pattern without approving on another person's behalf.

## Read-only publisher preflight (source only)
A future protected Preview job may call `scripts/release_publisher_preflight.py` after loading an independently approved, immutable plan and fetching exact workflow-run, artifact, and current main metadata directly from GitHub. The fixed Preview package, source SHA, run/artifact IDs, archive/APK hashes, Android version code, expected candidate certificate and separately approved official distribution certificate are all mandatory. Never source the official pin from the APK, candidate artifact, PR inputs, or a guessed Preview certificate. See the CLI `--help` and tests for inputs.

The current verifier requires a successful first-attempt push build on the current trusted main; a green integration PR is insufficient. The preflight only verifies the candidate and emits `signing_enabled: false`, never a release authorization and never a signing credential or APK output. No workflow dispatch, deployment environment, secrets, sign command, first-release exception or automatic publisher is enabled. Establish the reviewed official signer and first Preview lineage separately before enabling any protected publishing job.

## Post-sign handoff check (source only)
A future protected Preview signer may use `scripts/release_post_sign_verification.py` with the independently approved plan, the prior read-only preflight report, freshly fetched trusted GitHub run/artifact metadata and current main SHA, the exact original candidate archive, and the final signed APK plus its digest emitted inside the signing boundary. The gate re-runs candidate provenance/identity, checks the final certificate/package/version and exact final SHA, and confirms that only signing metadata changed inside the APK. It emits an audit record with publishing disabled. This check does not establish the first official release, verify an upgrade on a device or replace previous official-channel baseline validation.
