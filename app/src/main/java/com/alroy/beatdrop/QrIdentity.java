package com.alroy.beatdrop;

import java.util.UUID;

/** Random identity for a Firebase recipient QR; never shown as a local QR. */
final class QrIdentity {
    private QrIdentity() {}

    static String create() { return UUID.randomUUID().toString(); }

    static String validate(String id) {
        if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
            throw new IllegalArgumentException("Invalid identity");
        return id;
    }
}
