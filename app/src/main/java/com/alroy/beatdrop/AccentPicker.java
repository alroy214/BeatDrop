package com.alroy.beatdrop;

import android.content.Context;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.function.IntConsumer;

final class AccentPicker {
    private final EditText hex;
    private final EditText[] rgb = new EditText[3];
    private final SeekBar[] hsv = new SeekBar[3];
    private final TextView sample;
    private boolean updating;
    private int selected;
    private AccentPicker(Context context, LinearLayout root, int initial) {
        selected = initial;
        sample = new TextView(context); MaterialUi.rowTitle(sample);
        sample.setText(R.string.color_preview);
        sample.setGravity(android.view.Gravity.CENTER);
        sample.setMinHeight((int)(48 * context.getResources().getDisplayMetrics().density));
        root.addView(sample);
        hex = new EditText(context); hex.setSingleLine(true); hex.setHint(R.string.color_hex); root.addView(hex);
        LinearLayout row = new LinearLayout(context);
        int[] channels = {R.string.color_red, R.string.color_green, R.string.color_blue};
        for (int i = 0; i < 3; i++) {
            rgb[i] = new EditText(context); rgb[i].setHint(channels[i]);
            rgb[i].setInputType(InputType.TYPE_CLASS_NUMBER); rgb[i].setSingleLine(true);
            row.addView(rgb[i], new LinearLayout.LayoutParams(0, -2, 1));
        }
        root.addView(row);
        int[] titles = {R.string.color_hue, R.string.color_saturation, R.string.color_value};
        for (int i = 0; i < 3; i++) {
            TextView label = new TextView(context); MaterialUi.secondary(label); label.setText(titles[i]); root.addView(label);
            hsv[i] = new SeekBar(context); hsv[i].setMax(i == 0 ? 359 : 100);
            hsv[i].setContentDescription(context.getString(titles[i])); root.addView(hsv[i]);
            hsv[i].setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    if (fromUser && !updating) update(Color.HSVToColor(new float[]{
                            hsv[0].getProgress(), hsv[1].getProgress()/100f, hsv[2].getProgress()/100f}), true, true, false);
                }
                public void onStartTrackingTouch(SeekBar bar) {}
                public void onStopTrackingTouch(SeekBar bar) {}
            });
        }
        watch(hex, () -> {
            try { update(AccentColor.parse(hex.getText().toString()), false, true, true); hex.setError(null); }
            catch (IllegalArgumentException e) { hex.setError(context.getString(R.string.color_invalid)); }
        });
        for (EditText field : rgb) watch(field, () -> {
            try {
                update(AccentColor.rgb(Integer.parseInt(rgb[0].getText().toString()),
                        Integer.parseInt(rgb[1].getText().toString()), Integer.parseInt(rgb[2].getText().toString())),
                        true, false, true);
                for (EditText channel : rgb) channel.setError(null);
            } catch (IllegalArgumentException e) { field.setError(context.getString(R.string.color_rgb_invalid)); }
        });
        update(initial, true, true, true);
    }
    private void watch(EditText field, Runnable changed) {
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!updating) changed.run();
            }
            public void afterTextChanged(Editable s) {}
        });
    }
    private void update(int color, boolean setHex, boolean setRgb, boolean setHsv) {
        updating = true; selected = color;
        if (setHex) { hex.setText(AccentColor.hex(color)); hex.setError(null); }
        if (setRgb) {
            int[] values = {Color.red(color), Color.green(color), Color.blue(color)};
            for (int i = 0; i < 3; i++) { rgb[i].setText(Integer.toString(values[i])); rgb[i].setError(null); }
        }
        if (setHsv) {
            float[] values = new float[3]; Color.colorToHSV(color, values);
            hsv[0].setProgress(Math.min(359, Math.round(values[0])));
            hsv[1].setProgress(Math.round(values[1]*100)); hsv[2].setProgress(Math.round(values[2]*100));
        }
        sample.setBackgroundColor(color); sample.setTextColor(AccentColor.text(color));
        updating = false;
    }
    static void show(Context context, int initial, IntConsumer save) {
        android.widget.ScrollView scroll = new android.widget.ScrollView(context);
        LinearLayout content = new LinearLayout(context); content.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * context.getResources().getDisplayMetrics().density);
        content.setPadding(pad, pad, pad, pad); scroll.addView(content);
        AccentPicker picker = new AccentPicker(context, content, initial);
        AlertDialog dialog = MaterialUi.dialog(context).setTitle(R.string.custom_color)
                .setView(scroll).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                int h = AccentColor.parse(picker.hex.getText().toString());
                int rgb = AccentColor.rgb(Integer.parseInt(picker.rgb[0].getText().toString()),
                        Integer.parseInt(picker.rgb[1].getText().toString()), Integer.parseInt(picker.rgb[2].getText().toString()));
                if (h != rgb || h != picker.selected) throw new IllegalArgumentException("Unsynced color");
                save.accept(h); dialog.dismiss();
            } catch (IllegalArgumentException e) { picker.hex.setError(context.getString(R.string.color_invalid)); }
        }));
        dialog.show();
    }
}
