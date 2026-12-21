# Review: original Camera Go installation preflight

This branch adds an **inert script and review-only workflow template** (outside
`.github/workflows`). There is no active Actions workflow, secret, credential,
APK, guest installer configuration or trigger. It does not run on push, PR,
main or a normal BeatDrop build. The template checks that the fixture is already
staged before provisioning the emulator; it is not configured to acquire one.

## Future authorized runner inputs

Use a fresh stock `ubuntu-latest` GitHub runner with the API 37.0
`google_apis_ps16k` x86_64 emulator preset from
[the compatibility job](https://github.com/alroy214/BeatDrop/actions/runs/50707571367),
Android build-tools 37.0.0, and an explicitly selected running emulator serial.
That job reported ARM64 support but did not find Camera Go installed; it was
not installation evidence.

Before calling the script, an independently authorized **private runner-only**
delivery step must stage the existing supplied original APK as a regular file
inside `RUNNER_TEMP`. The script only accepts a local path in
`BEATDROP_CAMERA_GO_FIXTURE`; it does not fetch links or read credentials.
`BEATDROP_CAMERA_GO_EMULATOR_SERIAL` is the exact runner emulator serial, not
a physical/remote Android device. The private delivery step is not configured:
the known original is access-restricted, its public listing is not a stable
binary endpoint, and no already-authorized stock runner input was found.
Keep the APK out of source, logs, cache, public artifacts, and long-lived
runner directories. Do not put a credential URL in a workflow input.

The check uses the pinned byte digest, package and version, API 37 package signer,
and ARM64 ABI before normal Android install. It verifies the exact installed
base APK after installation. A pre-existing different APK is rejected without
replacement. No permissions are granted by the script. The recorded modern
signer pin is from independent Android apksigner verification of the exact
user-supplied bytes with Google signature lineage and source stamp. It is not
a custom signing key or a self-signed fixture.

`CAMERA_GO_INSTALL_VERIFIED` says only that the original package is installed.
It does not open Camera Go, synthesize a click, establish that the BeatDrop control
is present, validate foreground service, or verify notification Stop. A stock
runner install by itself cannot establish the cross-app integration required
for that separate end-to-end acceptance.
