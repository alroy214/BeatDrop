# BeatDrop Preview camera event button

Preview supports the two exact camera package names in its existing user-selected module scope. Secure, locked, or external-capture launches remain excluded. Stable does not ship a camera START receiver or Camera Go scope; its existing Pixel Camera handoff stays unchanged.

On Android 14 or later, first use **BeatDrop → Settings → Allow Pixel Camera / Camera Go to start events** and approve the trusted installed copy. The device's current certificate SHA-256 is shown and pinned only after that confirmation; this is a local consent decision, not a claim about a globally verified Google certificate. An untrusted or sideloaded copy must not be approved. Revoke in the same setting at any time. Package replacements with a different signer are denied until a new explicit approval.

The app accepts only the exact camera package and UID supplied by Android's broadcast transport and the currently installed signer matching that local approval. Without sender identity, prior consent, or Android 14 APIs, the path is unavailable. The private service still requires Android's video and notification permissions, and Android may deny a foreground start. There is no activity, prompt, retry, privilege exemption, camera capture, upload, or returned media on a camera-button tap.

Stock build assertions verify Preview vs Stable scope/receiver packaging and non-exported service. Policy tests do not substitute for an actual tap from a compatible installed Google camera; no camera binaries or additional runtime are installed by this proof.
