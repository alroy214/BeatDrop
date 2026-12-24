package com.alroy.beatdrop

import android.os.Build
import android.content.res.Configuration
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.alroy.foundation.appearance.*
import com.alroy.foundation.preferences.PreferencePolicy
import com.alroy.foundation.preferences.PreferencePolicy.ThemeMode
import com.google.android.material.color.MaterialColors

internal object SharedAppearanceHost {
    @JvmStatic
    fun resolve(appearance: Appearance, context: android.content.Context): AppearanceColors {
        val systemDark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        return appearanceForMode(
            AppearanceColors(appearance.readColor("accent"), appearance.readColor("surface"),
                appearance.readColor("foreground")),
            PreferencePolicy.resolveDarkTheme(ThemeMode.values()[appearance.night()], systemDark)
        )
    }

    @JvmStatic
    fun add(activity: AppCompatActivity, parent: LinearLayout, appearance: Appearance) {
        val view = ComposeView(activity)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            var state by remember {
                val initialAccent = appearance.readColor("accent")
                    ?: if (appearance.hasSharedAppearance()) null else when (appearance.palette()) {
                        0 -> null
                        6 -> appearance.custom()
                        else -> MaterialColors.getColor(
                            activity, com.google.android.material.R.attr.colorPrimary, 0xff6750a4.toInt()
                        )
                    }
                mutableStateOf(AppearanceSettings(
                    theme = ThemeMode.values()[appearance.night()],
                    dynamic = appearance.wallpaperEnabled(),
                    appearance = AppearanceColors(initialAccent,
                        appearance.readColor("surface"), appearance.readColor("foreground"))
                ))
            }
            var swatches by remember { mutableStateOf(appearance.swatches().mapNotNull { it.toIntOrNull() }) }
            val systemDark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            val dark = PreferencePolicy.resolveDarkTheme(state.theme, systemDark)
            val dynamic = Build.VERSION.SDK_INT >= 31 && state.dynamic && appearance.wallpaperAvailable()
            val base = if (Build.VERSION.SDK_INT >= 31 && dynamic) {
                if (dark) dynamicDarkColorScheme(activity) else dynamicLightColorScheme(activity)
            } else if (dark) {
                darkColorScheme(primary = Color(0xffcfbcff))
            } else {
                lightColorScheme(primary = Color(0xff6750a4))
            }
            val customized = customizedColors(base, appearanceForMode(state.appearance, dark), dynamic)
            // One surface: the panel sits inside a Settings card painted with
            // the user's custom background. Painting the Compose scheme's own
            // (dynamic/wallpaper) surface here made a mismatched navy block
            // inside that card (Preview 557). Anchor every surface role to
            // the card color the rest of Settings actually uses.
            val cardScheme = appearance.scheme(view)
            val scheme = if (cardScheme == null) customized else customized.copy(
                surface = Color(cardScheme.card),
                background = Color(cardScheme.card),
                surfaceContainerLowest = Color(cardScheme.card),
                surfaceContainerLow = Color(cardScheme.card),
                surfaceContainer = Color(cardScheme.nav),
                surfaceContainerHigh = Color(cardScheme.nav),
                surfaceContainerHighest = Color(cardScheme.nav),
                surfaceVariant = Color(cardScheme.nav),
                onSurface = Color(cardScheme.textOn(cardScheme.card)),
                onBackground = Color(cardScheme.textOn(cardScheme.card)),
                onSurfaceVariant = Color(cardScheme.textOn(cardScheme.nav)),
                outline = Color(cardScheme.outline),
                outlineVariant = Color(cardScheme.outline)
            )
            fun changeSwatches(colors: List<Int>) {
                swatches = colors.distinct().take(32)
                appearance.saveSwatches(swatches.joinToString(","))
            }
            MaterialTheme(colorScheme = scheme) {
                Box(Modifier.fillMaxWidth()) {
                    AppearancePanel(state, AppearanceStrings { key, args ->
                        activity.getString(resource(key), *args)
                    }, { change ->
                        val previous = state
                        state = change(state)
                        appearance.saveShared(state.theme.ordinal, state.dynamic, state.appearance.accent,
                            state.appearance.surface, state.appearance.foreground)
                        if (previous != state) activity.recreate()
                    }, PersonalPalette(swatches,
                        { changeSwatches(swatches + it) },
                        { changeSwatches(swatches.filterNot { color -> color == it }) }
                    ))
                }
            }
        }
        parent.addView(view, LinearLayout.LayoutParams(-1, -2))
    }

    private fun resource(key: AppearanceText): Int = when (key) {
        AppearanceText.THEME_APPLY_REPLACE_WALLPAPER -> R.string.shared_theme_apply_replace_wallpaper
        AppearanceText.THEME_APPLY_PALETTE -> R.string.shared_theme_apply_palette
        AppearanceText.UI_APPLY_THEME -> R.string.shared_ui_apply_theme
        AppearanceText.UI_CANCEL -> R.string.shared_ui_cancel
        AppearanceText.UI_THEME -> R.string.shared_ui_theme
        AppearanceText.UI_WALLPAPER_COLORS_REQUIRE_ANDROID_12_OR_LATER -> R.string.shared_ui_wallpaper_colors_require_android_12_or_later
        AppearanceText.UI_CUSTOM_COLORS -> R.string.shared_ui_custom_colors
        AppearanceText.THEME_SAVED_CUSTOM_COLORS -> R.string.shared_theme_saved_custom_colors
        AppearanceText.UI_ACCENT -> R.string.shared_ui_accent
        AppearanceText.UI_BACKGROUND -> R.string.shared_ui_background
        AppearanceText.UI_TEXT -> R.string.shared_ui_text
        AppearanceText.APPEARANCE_DEFAULT -> R.string.shared_appearance_default
        AppearanceText.APPEARANCE_CUSTOM -> R.string.shared_appearance_custom
        AppearanceText.UI_WALLPAPER_COLORS -> R.string.shared_ui_wallpaper_colors
        AppearanceText.PALETTE_GLACIER -> R.string.shared_palette_glacier
        AppearanceText.PALETTE_LAVENDER -> R.string.shared_palette_lavender
        AppearanceText.PALETTE_MATCHA -> R.string.shared_palette_matcha
        AppearanceText.PALETTE_MIDNIGHT -> R.string.shared_palette_midnight
        AppearanceText.PALETTE_OBSIDIAN -> R.string.shared_palette_obsidian
        AppearanceText.PALETTE_DEEP_OCEAN -> R.string.shared_palette_deep_ocean
        AppearanceText.UI_SUGGESTED_THEMES -> R.string.shared_ui_suggested_themes
        AppearanceText.DIALOG_COLOR_TITLE -> R.string.shared_dialog_color_title
        AppearanceText.UI_USE_DEFAULT -> R.string.shared_ui_use_default
        AppearanceText.UI_APPLY_COLOR -> R.string.shared_ui_apply_color
        AppearanceText.A11Y_HUE_SATURATION -> R.string.shared_a11y_hue_saturation
        AppearanceText.A11Y_BRIGHTNESS -> R.string.shared_a11y_brightness
        AppearanceText.A11Y_SELECTED_COLOR -> R.string.shared_a11y_selected_color
        AppearanceText.A11Y_ORIGINAL_COLOR -> R.string.shared_a11y_original_color
        AppearanceText.UI_HEX -> R.string.shared_ui_hex
        AppearanceText.UI_PRESET_COLORS -> R.string.shared_ui_preset_colors
        AppearanceText.A11Y_COLOR_HEX -> R.string.shared_a11y_color_hex
        AppearanceText.UI_MY_COLORS -> R.string.shared_ui_my_colors
        AppearanceText.A11Y_SAVED_COLOR_HEX -> R.string.shared_a11y_saved_color_hex
        AppearanceText.A11Y_REMOVE_SAVED_COLOR -> R.string.shared_a11y_remove_saved_color
        AppearanceText.A11Y_SAVE_COLOR -> R.string.shared_a11y_save_color
        AppearanceText.SAVED_COLOR_REMOVE_HINT -> R.string.shared_ui_hold_a_saved_color_to_remove_it
        AppearanceText.UI_RESTORE_DEFAULTS -> R.string.shared_ui_restore_defaults
        AppearanceText.UI_RESTORE_DEFAULTS_F21743C4 -> R.string.shared_ui_restore_defaults_f21743c4
        AppearanceText.DIALOG_RESET_SECTION_BODY -> R.string.shared_dialog_reset_section_body
        AppearanceText.A11Y_RESET_SECTION -> R.string.shared_a11y_reset_section
        AppearanceText.THEME_SYSTEM -> R.string.shared_theme_system
        AppearanceText.THEME_LIGHT -> R.string.shared_theme_light
        AppearanceText.THEME_DARK -> R.string.shared_theme_dark
    }
}
