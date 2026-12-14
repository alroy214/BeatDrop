# Roadmap
- 0.1: bootstrap, local Backlog parser/matcher and review prototype, CI candidate, original brand.
- 0.2: persistent state, event mode, MediaStore, adaptive Material 3 UI and settings. Port approved Pointify capsules.
- 0.3: separate Photos and WhatsApp feasibility experiments on owner device with synthetic/self data. Establish non-root fallback.
- 0.4: local stable QR identity and minimal public resolver, pending/ready/revoked, ownership and abuse controls.
- 0.5: durable end-to-end queue, retry/deduplication, dancer grouping, explicit retrospective approvals, tests.
- 1.0: signed public APK, privacy/compatibility notes, release verification, real-device acceptance.
Do not require arbitrary pilot or feature counts. Milestones follow actual evidence.

Owner priority: local video library, persistent selection and user-mediated sharing first; Google Photos integration second; WhatsApp integration third. Keep provider adapters separate and do not introduce automatic upload or sending in the local stage.

Initial durable local queue: one draft per video/normalized number, saved before launch, review required after handoff, user reconciliation and explicit retry, cancelled/sent history. No remote delivery status or unattended retry. QR resolver and provider automation still pending.

Provider action candidate adds explicit scoped in-process UI hooks, single action and strict checks. Actual Photos/WhatsApp compatibility remains unverified; version-specific private APIs and remote delivery confirmation are not implemented.
