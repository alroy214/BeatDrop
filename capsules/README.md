# Reusable capsules
Keep each capability isolated with a typed contract, implementation, fake/test and provenance record. Core app may not depend on Pointify runtime or secrets. Initial inventory (planned, not imported code):
| Capsule | Candidate source / boundary |
| --- | --- |
| DesignSystem | Pointify theme, tokens, vector icons, adaptive nav; adapt brand |
| Updates | Pointify channel selection, version validation, release notes, install intent |
| Diagnostics | Local opt-in redacted diagnostics and export |
| ReleaseEngineering | Pointify gates, signing, preview and direct APK publication |
| Media | Android MediaStore, explicit event boundaries |
| Photos | Existing backup and user-authorized link provider |
| WhatsApp | Explicit self-chat import and recipient delivery adapter |
| QR | Random ID, pending/ready/revoked resolver |
For each actual reuse record source path, exact commit, license/attribution, changes and tests. No copying unrelated pointer engine.
