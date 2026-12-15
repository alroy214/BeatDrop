# Drive video delivery
Google Photos can keep its own automatic backup. BeatDrop does not infer that a video appeared in Drive from that backup. The supported non-root path uses Google's official Drive API and narrow per-file `drive.file` authorization.

1. The user chooses one local event video and explicitly asks to upload it. Begin a private resumable upload, keep the session URI in app-private storage if it must outlive the foreground, and continue from the acknowledged byte range if interrupted. Never treat a partial response, Photos status, or another file with the same name as a completed upload.
2. A successful final Drive response with a file ID is the trigger for the uploaded state. This is more direct than a webhook for videos uploaded by BeatDrop. Google Drive change notifications can only report files already in Drive; they cannot watch Google Photos backup.
3. If a recipient QR is requested, show a separate confirmation that anyone with this exact link can view the file, or use named recipient access when available. Do not create this permission at upload time. Send the QR resolver a playable link only after Drive confirms the intended permission. Never send an upload session URL, access token, local content URI, or video bytes to Firebase.
4. Keep previously saved Photos links in place. No Google Photos hook is required for the Drive transfer. Do not use any unofficial access to another app's state.

This patch implements the official request/response layer and the offline fixture. Connecting Android consent requires the dedicated Preview OAuth Android client for the exact package and persistent signer. UI, retry scheduling, QR publication, Google authorization and live upload are not enabled by this patch.

Official references: [resumable video upload](https://developers.google.com/workspace/drive/api/guides/manage-uploads), [per-file scope](https://developers.google.com/workspace/drive/api/guides/api-specific-auth), and [Drive sharing permissions](https://developers.google.com/workspace/drive/api/guides/manage-sharing).
