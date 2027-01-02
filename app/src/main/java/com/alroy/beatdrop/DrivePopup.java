package com.alroy.beatdrop;

import android.content.Intent;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.DialogFragment;
import java.util.function.Consumer;

/** Shows the Drive popup inside the current activity; Home behind it is untouched. */
final class DrivePopup {
    static final String RESULT = "driveDelivery";

    private DrivePopup() {}

    static boolean show(AppCompatActivity host, Intent intent, Consumer<Bundle> onResult) {
        try {
            Class<?> type = Class.forName("com.alroy.beatdrop.DriveDeliveryActivity");
            DialogFragment popup =
                    (DialogFragment) type.getDeclaredConstructor().newInstance();
            Bundle extras = intent.getExtras();
            popup.setArguments(extras == null ? new Bundle() : new Bundle(extras));
            host.getSupportFragmentManager()
                    .setFragmentResultListener(
                            RESULT, host, (key, bundle) -> onResult.accept(bundle));
            popup.show(host.getSupportFragmentManager(), RESULT);
            return true;
        } catch (ReflectiveOperationException | ClassCastException e) {
            return false;
        }
    }
}
