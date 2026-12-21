package com.alroy.beatdrop;

import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class SettingsActivity extends AppCompatActivity {
    private Appearance appearance;
    @Override public void onCreate(Bundle state) {
        appearance = new Appearance(this);
        appearance.apply(this);
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom);
            return insets;
        });
        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        TextView title = new TextView(this); title.setText(R.string.settings_title); title.setTextSize(26); root.addView(title);
        MaterialButton color = new MaterialButton(this); color.setText(R.string.choose_color); root.addView(color);
        color.setOnClickListener(v -> new MaterialAlertDialogBuilder(this).setTitle(R.string.choose_color)
                .setSingleChoiceItems(R.array.color_choices, appearance.palette(), (d, i) -> {
                    d.dismiss();
                    if (i == 6) AccentPicker.show(this, appearance.custom(), value -> {
                        appearance.saveCustom(value); setResult(RESULT_OK); recreate();
                    });
                    else { appearance.savePalette(i); setResult(RESULT_OK); recreate(); }
                }).setNegativeButton(android.R.string.cancel, null).show());
        MaterialButton night = new MaterialButton(this); night.setText(R.string.choose_theme); root.addView(night);
        night.setOnClickListener(v -> new MaterialAlertDialogBuilder(this).setTitle(R.string.choose_theme)
                .setSingleChoiceItems(R.array.theme_choices, appearance.night(), (d, i) -> {
                    appearance.saveNight(i); setResult(RESULT_OK); d.dismiss(); recreate();
                }).setNegativeButton(android.R.string.cancel, null).show());
        TextView mode = new TextView(this); mode.setText(R.string.mode_summary); root.addView(mode);
        TextView details = new TextView(this); details.setText(R.string.mode_details); root.addView(details);
        TextView xposed = new TextView(this); root.addView(xposed);
        xposed.setText(XposedStatus.isModuleLoaded() ? R.string.xposed_loaded : R.string.xposed_inactive);
        if (CameraStartApproval.available(this)) {
            addCameraApproval(root, CameraEventPolicy.CAMERA, R.string.camera_start_pixel);
            addCameraApproval(root, CameraEventPolicy.CAMERA_GO, R.string.camera_start_go);
        }
        MaterialButton back = new MaterialButton(this); back.setText(R.string.settings_done); root.addView(back);
        back.setOnClickListener(v -> { setResult(RESULT_OK); finish(); });
        appearance.tint(root);
    }

    private void addCameraApproval(LinearLayout root, String pkg, int nameResource) {
        String name = getString(nameResource);
        MaterialButton button = new MaterialButton(this);
        button.setText(getString(CameraStartApproval.hasApproval(this, pkg)
                ? R.string.camera_start_manage : R.string.camera_start_allow, name));
        root.addView(button);
        button.setOnClickListener(v -> {
            boolean current = CameraStartApproval.hasApproval(this, pkg);
            String signer = CameraStartApproval.installedSigner(this, pkg);
            MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                    .setTitle(name).setNegativeButton(android.R.string.cancel, null);
            if (current) {
                dialog.setMessage(R.string.camera_start_revoke_message)
                        .setPositiveButton(R.string.camera_start_revoke, (d, i) -> {
                            CameraStartApproval.revoke(this, pkg);
                            recreate();
                        }).show();
            } else if (signer == null) {
                dialog.setMessage(R.string.camera_start_unavailable).show();
            } else {
                dialog.setMessage(getString(R.string.camera_start_confirm, name, pkg, signer))
                        .setPositiveButton(R.string.camera_start_approve, (d, i) -> {
                            if (CameraStartApproval.approve(this, pkg, signer)) recreate();
                            else new MaterialAlertDialogBuilder(this).setMessage(R.string.camera_start_unavailable)
                                    .setPositiveButton(android.R.string.ok, null).show();
                        }).show();
            }
        });
    }
}
