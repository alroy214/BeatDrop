package com.alroy.beatdrop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONException;
import org.json.JSONObject;

/** Official Drive REST calls for a foreground, already authorized drive.file session. */
final class DriveHttpTransport implements DriveVideoUpload.Transport {
    private final String bearer;
    DriveHttpTransport(String bearer) {
        if (bearer == null || bearer.isBlank() || bearer.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Missing Drive authorization");
        }
        this.bearer = bearer;
    }

    @Override public DriveVideoUpload.Response exchange(String method, URI url,
            Map<String, String> headers, byte[] body) throws IOException {
        if (!"https".equals(url.getScheme()) || !"www.googleapis.com".equals(url.getHost())
                || url.getPort() != -1 || url.getRawUserInfo() != null) {
            throw new IOException("Unexpected Drive API endpoint");
        }
        HttpsURLConnection c = (HttpsURLConnection) url.toURL().openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(30_000);
            c.setRequestMethod(method);
            c.setRequestProperty("Authorization", "Bearer " + bearer);
            for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
            if ("GET".equals(method)) {
                if (body.length != 0) throw new IOException("Unexpected Drive metadata body");
            } else {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = c.getOutputStream()) { out.write(body); }
            }
            int status = c.getResponseCode();
            String id = null;
            String webViewLink = null;
            String generatedId = null, permissionId = null, size = null, sha256 = null;
            boolean ownedByMe = false, untrashed = false;
            String email = null, mimeType = null, anyoneState = null;
            if (status == 200 || status == 201) {
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream data = new ByteArrayOutputStream();
                    byte[] buffer = new byte[1024];
                    for (int count; (count = in.read(buffer)) != -1; ) {
                        if (data.size() + count > 8192) throw new IOException("Unexpected Drive response length");
                        data.write(buffer, 0, count);
                    }
                    if (data.size() > 0) {
                        JSONObject dataObject = new JSONObject(new String(data.toByteArray(), StandardCharsets.UTF_8));
                        id = dataObject.optString("id", null);
                        webViewLink = dataObject.optString("webViewLink", null);
                        org.json.JSONArray ids = dataObject.optJSONArray("ids");
                        if (ids != null && ids.length() == 1) generatedId = ids.optString(0, null);
                        JSONObject user = dataObject.optJSONObject("user");
                        if (user != null) {
                            permissionId = user.optString("permissionId", null);
                            email = user.optString("emailAddress", null);
                        }
                        size = dataObject.optString("size", null);
                        sha256 = dataObject.optString("sha256Checksum", null);
                        ownedByMe = dataObject.optBoolean("ownedByMe", false);
                        untrashed = Boolean.FALSE.equals(dataObject.opt("trashed"));
                        mimeType = dataObject.optString("mimeType", null);
                        org.json.JSONArray permissions = dataObject.optJSONArray("permissions");
                        if (permissions != null && dataObject.optString("nextPageToken", "").isEmpty()) {
                            anyoneState = "ABSENT";
                            for (int i = 0; i < permissions.length(); i++) {
                                JSONObject p = permissions.getJSONObject(i);
                                if (!p.has("type")) { anyoneState = "INVALID"; break; }
                                if (!"anyone".equals(p.getString("type"))) continue;
                                if (!"ABSENT".equals(anyoneState) || !"reader".equals(p.optString("role"))
                                        || !Boolean.FALSE.equals(p.opt("allowFileDiscovery"))) {
                                    anyoneState = "INVALID"; break;
                                }
                                anyoneState = "EXACT";
                            }
                        }
                    }
                } catch (JSONException invalid) { throw new IOException("Invalid Drive response"); }
            }
            return new DriveVideoUpload.Response(status, c.getHeaderField("Location"), c.getHeaderField("Range"),
                    id, webViewLink, generatedId, permissionId, size, sha256, ownedByMe, email, mimeType, untrashed, anyoneState);
        } finally { c.disconnect(); }
    }
}
