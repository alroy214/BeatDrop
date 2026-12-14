package com.alroy.beatdrop.fixtures;

import android.app.Activity;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Offline synthetic fixture. Does not contain vendor code or any network permission. */
public final class ProviderFixture extends Activity {
    private LinearLayout root;
    private String scenario;
    private final String fixtureLink = "https://photos.app.goo.gl/BeatDropSyntheticFixture";
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(32*getResources().getDisplayMetrics().density);
        root.setPadding(pad,pad*2,pad,pad);
        setContentView(root);
        if ("fixture.settings".equals(getIntent().getAction())) {
            text("OFFLINE SETTINGS FIXTURE");
            android.widget.FrameLayout wrapper = new android.widget.FrameLayout(this);
            Button settings = new Button(this);
            settings.setText("Photos settings"); settings.setAllCaps(false);
            settings.setOnClickListener(v -> text("ORIGINAL_SETTINGS_CLICKED"));
            wrapper.addView(settings, new android.widget.FrameLayout.LayoutParams(-1,-2));
            root.addView(wrapper, new LinearLayout.LayoutParams(-1,-2));
            return;
        }
        if ("fixture.configure".equals(getIntent().getAction())) {
            getPreferences(MODE_PRIVATE).edit().putString("scenario",getIntent().getStringExtra("scenario")).commit();
            text("FIXTURE_CONFIGURED"); return;
        }
        scenario=getPreferences(MODE_PRIVATE).getString("scenario","success");
        if (getPackageName().equals("com.alroy.beatdrop.fixture.photos")) photos();
        else whatsapp();
    }
    private TextView text(String value) {
        TextView v=new TextView(this); v.setText(value); v.setTextSize(18); root.addView(v); return v;
    }
    private Button button(String label,Runnable click) {
        Button b=new Button(this); b.setText(label); b.setAllCaps(false); root.addView(b);
        b.setOnClickListener(v->click.run()); return b;
    }
    private void photos() {
        text("OFFLINE PHOTOS FIXTURE");
        text("no-backup".equals(scenario)?"Not backed up":"Backed up");
        button("Share",()-> {
            root.removeAllViews(); text("OFFLINE SHARE FIXTURE");
            button("Create link",()-> {
                text("FIXTURE_CREATE_LINK_ONCE");
                ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("synthetic",fixtureLink));
            });
        });
    }
    private void whatsapp() {
        text("OFFLINE WHATSAPP FIXTURE");
        TextView header=text("wrong-recipient".equals(scenario)?"+12025550101":"+12025550100");
        header.setId(getResources().getIdentifier("conversation_contact_name","id",getPackageName()));
        EditText draft=new EditText(this);
        draft.setText("wrong-message".equals(scenario)?"Wrong synthetic draft":fixtureLink);
        root.addView(draft);
        button("Send",()-> {
            int count=getPreferences(MODE_PRIVATE).getInt("send_count",0)+1;
            getPreferences(MODE_PRIVATE).edit().putInt("send_count",count).commit();
            root.removeAllViews(); text("SYNTHETIC_SEND_COUNT="+count);
        });
    }
}
