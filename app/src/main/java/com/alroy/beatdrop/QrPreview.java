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
    static void showDynamic(Context context,String url) {
        java.net.URI parsed=java.net.URI.create(url);
        String origin=ResolverStore.validOrigin("https://"+parsed.getHost());
        if(!url.matches(java.util.regex.Pattern.quote(origin)+"/v/[A-Za-z0-9_-]{43}"))
            throw new IllegalArgumentException("Only a server QR is supported");
        String payload=url;
        int title=R.string.qr_dynamic,description=R.string.qr_dynamic_note;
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
        root.setPadding(pad, pad, pad, pad);
        TextView note = new TextView(context);
        note.setText(description); root.addView(note);
        ImageView image = new ImageView(context); image.setImageBitmap(bitmap);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER); image.setAdjustViewBounds(true);
        image.setContentDescription(context.getString(title));
        root.addView(image, new LinearLayout.LayoutParams(-1, -2));
        new MaterialAlertDialogBuilder(context).setTitle(title)
                .setView(root).setPositiveButton(android.R.string.ok, null).show();
    }
}
