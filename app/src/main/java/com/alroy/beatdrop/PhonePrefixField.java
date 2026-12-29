package com.alroy.beatdrop;

import android.app.Activity;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Phone field with a searchable country-prefix picker (default +972, no hint). */
final class PhonePrefixField {
    private static final String[][] COUNTRIES = {
        {"Israel", "+972"}, {"United States", "+1"}, {"United Kingdom", "+44"},
        {"Germany", "+49"}, {"France", "+33"}, {"Spain", "+34"}, {"Italy", "+39"},
        {"Netherlands", "+31"}, {"Belgium", "+32"}, {"Switzerland", "+41"},
        {"Austria", "+43"}, {"Poland", "+48"}, {"Ukraine", "+380"}, {"Russia", "+7"},
        {"Turkey", "+90"}, {"Greece", "+30"}, {"Portugal", "+351"}, {"Ireland", "+353"},
        {"Sweden", "+46"}, {"Norway", "+47"}, {"Denmark", "+45"}, {"Finland", "+358"},
        {"Czechia", "+420"}, {"Hungary", "+36"}, {"Romania", "+40"}, {"Bulgaria", "+359"},
        {"Croatia", "+385"}, {"Canada", "+1"}, {"Mexico", "+52"}, {"Brazil", "+55"},
        {"Argentina", "+54"}, {"Chile", "+56"}, {"Colombia", "+57"}, {"Australia", "+61"},
        {"New Zealand", "+64"}, {"India", "+91"}, {"China", "+86"}, {"Japan", "+81"},
        {"South Korea", "+82"}, {"South Africa", "+27"}, {"Egypt", "+20"},
        {"United Arab Emirates", "+971"}, {"Saudi Arabia", "+966"}, {"Jordan", "+962"},
        {"Lebanon", "+961"}, {"Cyprus", "+357"}, {"Georgia", "+995"}, {"Armenia", "+374"}
    };

    final LinearLayout view;
    private final MaterialButton prefixButton;
    private final TextInputEditText number;
    private String prefix = "+972";

    PhonePrefixField(Activity activity, String initial) {
        view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.HORIZONTAL);
        prefixButton = new MaterialButton(activity, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        prefixButton.setText(prefix);
        prefixButton.setOnClickListener(v -> pick(activity));
        view.addView(prefixButton);
        TextInputLayout layout = new TextInputLayout(activity, null,
                com.google.android.material.R.attr.textInputOutlinedStyle);
        number = new TextInputEditText(activity);
        number.setInputType(InputType.TYPE_CLASS_PHONE);
        layout.addView(number);
        view.addView(layout, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (initial != null && !initial.trim().isEmpty()) {
            String digits = initial.replaceAll("[^0-9]", "");
            for (String[] country : COUNTRIES) {
                String code = country[1].substring(1);
                if (initial.trim().startsWith(country[1]) && digits.length() > code.length()) {
                    prefix = country[1];
                    prefixButton.setText(prefix);
                    number.setText(digits.substring(code.length()));
                    break;
                }
            }
            if (number.getText() == null || number.getText().length() == 0) {
                number.setText(digits.startsWith("0") ? digits.substring(1) : digits);
            }
        }
    }

    private void pick(Activity activity) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        EditText search = new EditText(activity);
        search.setSingleLine(true);
        panel.addView(search);
        ListView list = new ListView(activity);
        List<String> labels = new ArrayList<>();
        for (String[] country : COUNTRIES) labels.add(country[0] + "  " + country[1]);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_list_item_1, labels);
        list.setAdapter(adapter);
        panel.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 900));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                adapter.getFilter().filter(s.toString().toLowerCase(Locale.ROOT));
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        android.app.Dialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(panel).create();
        list.setOnItemClickListener((parent, item, position, id) -> {
            String label = adapter.getItem(position);
            if (label != null) {
                prefix = label.substring(label.lastIndexOf(' ') + 1);
                prefixButton.setText(prefix);
            }
            dialog.dismiss();
        });
        dialog.show();
    }

    String value() {
        String digits = String.valueOf(number.getText()).replaceAll("[^0-9]", "");
        if (digits.startsWith("0")) digits = digits.substring(1);
        return digits.isEmpty() ? "" : prefix + digits;
    }
}
