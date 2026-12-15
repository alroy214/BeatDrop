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
        TextView title = new TextView(this); title.setText(R.string.settings_title); MaterialUi.header(title); root.addView(title);
        LinearLayout appearanceCard=MaterialUi.section(root,R.string.appearance_section);
        MaterialButton color = new MaterialButton(this); color.setText(R.string.choose_color); appearanceCard.addView(color);
        color.setOnClickListener(v -> new MaterialAlertDialogBuilder(this).setTitle(R.string.choose_color)
                .setSingleChoiceItems(R.array.color_choices, appearance.palette(), (d, i) -> {
                    d.dismiss();
                    if (i == 6) AccentPicker.show(this, appearance.custom(), value -> {
                        appearance.saveCustom(value); setResult(RESULT_OK); recreate();
                    });
                    else { appearance.savePalette(i); setResult(RESULT_OK); recreate(); }
                }).setNegativeButton(android.R.string.cancel, null).show());
        MaterialButton night = new MaterialButton(this); night.setText(R.string.choose_theme); appearanceCard.addView(night);
        night.setOnClickListener(v -> new MaterialAlertDialogBuilder(this).setTitle(R.string.choose_theme)
                .setSingleChoiceItems(R.array.theme_choices, appearance.night(), (d, i) -> {
                    appearance.saveNight(i); setResult(RESULT_OK); d.dismiss(); recreate();
                }).setNegativeButton(android.R.string.cancel, null).show());
        LinearLayout sharingCard=MaterialUi.section(root,R.string.sharing_section);
        MaterialButton message = new MaterialButton(this); message.setText(R.string.message_template); sharingCard.addView(message);
        message.setOnClickListener(v -> MessageEditor.show(this,null,() -> setResult(RESULT_OK)));
        MaterialButton resolver = new MaterialButton(this); resolver.setText(R.string.resolver_settings); sharingCard.addView(resolver);
        resolver.setOnClickListener(v -> ResolverUi.settings(this));
        LinearLayout integrationCard=MaterialUi.section(root,R.string.integration_section);
        TextView mode = new TextView(this); mode.setText(R.string.mode_summary); integrationCard.addView(mode);
        TextView details = new TextView(this); details.setText(R.string.mode_details); integrationCard.addView(details);
        TextView xposed = new TextView(this); integrationCard.addView(xposed);
        xposed.setText(XposedStatus.isModuleLoaded() ? R.string.xposed_loaded : R.string.xposed_inactive);
        MaterialButton back = new MaterialButton(this); back.setText(R.string.settings_done); root.addView(back);
        back.setOnClickListener(v -> { setResult(RESULT_OK); finish(); });
        appearance.tint(root);
    }
}
