package com.alroy.beatdrop;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.common.BitMatrix;

final class QrPreview {
    private QrPreview() {}
    static void show(Context context, String payload, boolean direct) {
        final Bitmap bitmap;
        try {
            BitMatrix matrix = new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 768, 768);
            int size = matrix.getWidth();
            int[] pixels = new int[size * size];
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++)
                pixels[y * size + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
            bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
        } catch (WriterException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot generate QR", e);
        }
        LinearLayout root = new LinearLayout(context); root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * context.getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad); root.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        TextView note = new TextView(context); MaterialUi.secondary(note);
        boolean video = payload.contains("/v/"); note.setGravity(android.view.Gravity.CENTER); note.setText(video ? R.string.delivery_qr_confirm_message : direct ? R.string.qr_direct_note : R.string.qr_local_note); root.addView(note);
        ImageView image = new ImageView(context); image.setImageBitmap(bitmap);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER); image.setAdjustViewBounds(true);
        image.setContentDescription(video ? "Video QR" : context.getString(direct ? R.string.qr_direct : R.string.qr_local));
        root.addView(image, new LinearLayout.LayoutParams(-1, -2)); if (video) { TextView payloadView = new TextView(context); MaterialUi.secondary(payloadView); payloadView.setGravity(android.view.Gravity.CENTER); payloadView.setTextIsSelectable(true); payloadView.setText(payload); root.addView(payloadView); }
        MaterialUi.dialog(context).setTitle(video ? "Video QR" : context.getString(direct ? R.string.qr_direct : R.string.qr_local))
                .setView(root).setPositiveButton(video ? "Close" : context.getString(android.R.string.ok), null).show();
    }
}
