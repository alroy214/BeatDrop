package com.alroy.beatdrop;

import android.content.Context;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import com.google.android.material.button.MaterialButton;
import java.util.ArrayList;
import java.util.List;

/**
 * The one general info dialog: every multi-option input (email,
 * username, phone, links) goes through here. Rows can be added and
 * removed, fields use MaterialUi.field alignment, validation stays
 * in place with the error on the offending row. Dot reviews design
 * on the shared board (PR #219).
 */
final class InfoDialog {
    interface Validator { String error(String value); }
    interface OnSave { void save(List<String> values); }

    private final Context context;
    private final int title;
    private final int hint;
    private final int inputType;
    private final boolean multi;
    private final List<String> initial;
    private final Validator validator;
    private final OnSave onSave;

    private InfoDialog(Builder builder) {
        context = builder.context;
        title = builder.title;
        hint = builder.hint;
        inputType = builder.inputType;
        multi = builder.multi;
        initial = builder.initial;
        validator = builder.validator;
        onSave = builder.onSave;
    }

    static final class Builder {
        private final Context context;
        private int title;
        private int hint;
        private int inputType = android.text.InputType.TYPE_CLASS_TEXT;
        private boolean multi;
        private List<String> initial = List.of("");
        private Validator validator = value -> null;
        private OnSave onSave = values -> { };
        Builder(Context context) { this.context = context; }
        Builder title(int value) { title = value; return this; }
        Builder hint(int value) { hint = value; return this; }
        Builder inputType(int value) { inputType = value; return this; }
        Builder multi(boolean value) { multi = value; return this; }
        Builder initial(List<String> value) { initial = value; return this; }
        Builder validator(Validator value) { validator = value; return this; }
        Builder onSave(OnSave value) { onSave = value; return this; }
        InfoDialog build() { return new InfoDialog(this); }
    }

    void show() {
        LinearLayout content = MaterialUi.column(context);
        int inset = MaterialUi.dp(context, 24);
        content.setPaddingRelative(inset, MaterialUi.dp(context, 8), inset, 0);
        LinearLayout rows = MaterialUi.column(context);
        content.addView(rows);
        List<EditText> fields = new ArrayList<>();
        Runnable[] addRow = new Runnable[1];
        java.util.function.Consumer<String> add = value -> {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            EditText field = new EditText(context);
            field.setSingleLine(true);
            field.setInputType(inputType);
            field.setText(value);
            field.setContentDescription(context.getString(hint));
            LinearLayout wrapped = MaterialUi.field(context, field, hint);
            wrapped.setPaddingRelative(0, 0, 0, 0);
            row.addView(wrapped, new LinearLayout.LayoutParams(0, -2, 1));
            fields.add(field);
            if (multi) {
                MaterialButton remove = new MaterialButton(context, null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle);
                remove.setText(R.string.info_remove);
                remove.setAllCaps(false);
                LinearLayout.LayoutParams removeParams =
                        new LinearLayout.LayoutParams(-2, -2);
                removeParams.setMarginStart(MaterialUi.dp(context, 8));
                row.addView(remove, removeParams);
                remove.setOnClickListener(v -> {
                    if (fields.size() <= 1) { field.setText(""); return; }
                    fields.remove(field);
                    rows.removeView(row);
                });
            }
            rows.addView(row, MaterialUi.spaced(context, 8));
        };
        if (initial.isEmpty()) add.accept("");
        else initial.forEach(add);
        if (multi) {
            MaterialButton addButton = new MaterialButton(context, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            addButton.setText(R.string.info_add);
            addButton.setAllCaps(false);
            addButton.setOnClickListener(v -> add.accept(""));
            content.addView(addButton, MaterialUi.spaced(context, 8));
        }
        ScrollView scroll = new ScrollView(context);
        scroll.addView(content);
        androidx.appcompat.app.AlertDialog dialog = MaterialUi.dialog(context)
                .setTitle(title).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(
                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    List<String> values = new ArrayList<>();
                    for (EditText field : fields) {
                        String value = field.getText().toString().trim();
                        if (value.isEmpty() && multi) continue;
                        String error = validator.error(value);
                        if (error != null) { field.setError(error); return; }
                        values.add(value);
                    }
                    dialog.dismiss();
                    onSave.save(values);
                }));
        dialog.show();
    }
}
