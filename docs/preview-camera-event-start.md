# BeatDrop Preview camera event button

Only BeatDrop Preview selects Camera Go's original package (com.google.android.apps.cameralite) in the module's existing, user-selected scope. Pixel Camera remains supported. The gray and white button uses only the safe lower camera area: secure/locked and external capture launches remain excluded. The Stable module metadata and existing Pixel Camera button, position, and OPEN_EVENT action are unchanged.

A Preview tap requests only a local START. The existing Android notification and full video permissions must already be granted, its private service remains unexported, and Android can deny the foreground start. The application does not open or show a prompt from the camera button. It performs no capture or upload. No credentials, installation of a module manager, or camera APK are included.

Local policy tests cover approved package names, locked and capture exclusions, legacy placement, Preview placement, and the one-shot internal request. These are not an installed compatible Camera Go tap test.
