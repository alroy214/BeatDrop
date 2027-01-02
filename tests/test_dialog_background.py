import pathlib
root=pathlib.Path(__file__).resolve().parents[1]
mat=(root/'app/src/main/java/com/alroy/beatdrop/MaterialUi.java').read_text()
app=(root/'app/src/main/java/com/alroy/beatdrop/Appearance.java').read_text()

def test_dialog_uses_host_wallpaper_palette_not_overlay_or_black():
    assert 'schemeForHost(host)' in mat
    assert 'getWindow().getDecorView()' in mat
    assert 'setDimAmount(0.32f)' in mat
    assert 'setDimAmount(0.62f)' not in mat
    assert '0.88f' in mat  # background visible above/below tall dialogs

def test_tint_falls_back_to_theme_surface_instead_of_black_window():
    assert 'if (scheme == null) scheme = themeScheme(view);' in app
    assert 'Scheme schemeForHost' in app
