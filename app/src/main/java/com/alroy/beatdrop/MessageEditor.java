package com.alroy.beatdrop;

import android.text.InputType;
import android.widget.EditText;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

final class MessageEditor {
    private MessageEditor() {}
    static void show(AppCompatActivity a, String video, Runnable changed) {
        MessageStore store = new MessageStore(a);
        EditText field = new EditText(a);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setMinLines(3);
        field.setText(video == null ? store.global() : store.forVideo(video));
        var builder = new MaterialAlertDialogBuilder(a).setTitle(video == null
                ? R.string.message_template : R.string.message_for_video)
                .setMessage(R.string.message_template_help).setView(field)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,null);
        if (video != null) builder.setNeutralButton(R.string.message_use_default,(d,w) -> {
            store.resetVideo(video); changed.run();
        });
        var dialog = builder.create();
        dialog.setOnShowListener(d -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        if (video == null) store.saveGlobal(field.getText().toString());
                        else store.saveVideo(video,field.getText().toString());
                        dialog.dismiss(); changed.run();
                    } catch (IllegalArgumentException failure) { field.setError(a.getString(R.string.message_invalid)); }
                }));
        dialog.show();
    }
}
