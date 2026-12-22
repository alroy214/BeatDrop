# Pointify shared appearance source snapshot

This directory contains the unchanged Pointify shared picker and preferences policy already selected in BeatDrop #76:

- [Shared appearance source revision](https://github.com/alroy214/Pointify/tree/973110fa635c63997fabe144a12e053d77582f7e/shared/android-appearance) for the four Kotlin files.
- [Shared preference policy revision](https://github.com/alroy214/Pointify/tree/2bc2c4d09716617eef82dc2c0e4f007927d07873/shared/android-preferences) for the Java policy.

Update as one reviewed source snapshot by fetching the exact pinned upstream versions. `upstream.sha256` is checked at Gradle configuration so ordinary and official builds use the same reviewed sources without runtime network access or changes to the signing workflow. Picker logic belongs upstream; the BeatDrop-local host is `SharedAppearanceHost.kt`.
