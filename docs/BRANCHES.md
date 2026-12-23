# Branch and build model

One source of truth: **`main`**. Everything that ships is on `main`;
everything else is a short-lived branch on its way there.

## Branches

- `main` — the only long-lived branch. Protected; merges need green
  `required-validation`.
- Short-lived work branches (`feat/…`, `fix/…`, `docs/…`) — one focused
  change, one PR into `main`, deleted after merge.
- No long-lived integration, preview, or stable branches. If work is
  not ready for `main`, it stays in its PR, not in a parallel universe.

## Preview vs Stable are builds, not branches

Both are built from the same commit on `main`; the difference is a
build property, not a branch:

- **Stable** — package `com.alroy.beatdrop`, the installable candidate
  (`stable-candidate-N` releases). Camera button broker enabled.
- **Preview** — package `com.alroy.beatdrop.preview`, built with
  `-PbeatDropPreview=true` (PR candidates and `preview-N` releases),
  so it installs beside Stable without replacing it.

Same code, same commit, two packages. A fix lands once, on `main`,
and both builds pick it up.

## Camera button (issue #44)

- Short tap: one-video mode — active until the next video ends, tap
  again stops.
- Long press: persistent event. Tap stops it.
- No double tap, no enrollment or prerequisite gate, no dialog.
- The camera stays foreground; filming is never interrupted or reset.
- The button shows the state: gray off, amber "1" one-video, green
  dot persistent. Its position is fixed and does not move.
- Camera Go is equivalent to Pixel Camera for this project, one-to-one;
  the Camera Go emulator proof in CI is the real-path gate.
