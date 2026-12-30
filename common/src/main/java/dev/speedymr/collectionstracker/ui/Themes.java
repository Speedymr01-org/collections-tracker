package dev.speedymr.collectionstracker.ui;

import dev.speedymr.collectionstracker.config.TrackerConfig;

/** Curated accent palettes shared by the configuration screen and the HUD. */
public final class Themes {
    public record Palette(
            String key,
            String label,
            int accent,
            int accentSecondary,
            int positive,
            int warning,
            int danger,
            int panel,
            int panelAlt,
            int border,
            int text,
            int textMuted,
            int rowHover,
            int barTrack
    ) {
    }

    private static final Palette AURORA = new Palette("aurora", "Aurora", rgb(0x3DE1D3), rgb(0x5B8CFF),
            rgb(0x6EE7A8), rgb(0xFFC857), rgb(0xFF6B81), rgb(0x0B1220), rgb(0x111B30), rgb(0x263856),
            rgb(0xF3F7FF), rgb(0x93A4C3), rgb(0x16243C), rgb(0x1C2A44));
    private static final Palette EMBER = new Palette("ember", "Ember", rgb(0xFFB347), rgb(0xFF6F61),
            rgb(0x8CE99A), rgb(0xFFD166), rgb(0xFF6B6B), rgb(0x150F0D), rgb(0x201712), rgb(0x4A3326),
            rgb(0xFFF5E8), rgb(0xC8AA95), rgb(0x2C1F17), rgb(0x322218));
    private static final Palette VIOLET = new Palette("violet", "Violet", rgb(0xB58CFF), rgb(0xF472B6),
            rgb(0x7CE8B5), rgb(0xFFD166), rgb(0xFB7185), rgb(0x100D1D), rgb(0x18132B), rgb(0x372C59),
            rgb(0xF7F2FF), rgb(0xAD9FC9), rgb(0x241C3D), rgb(0x2A2147));
    private static final Palette MINT = new Palette("mint", "Mint", rgb(0x6EE7A8), rgb(0x34D399),
            rgb(0x86EFAC), rgb(0xFDE68A), rgb(0xFB7185), rgb(0x0A1412), rgb(0x10201C), rgb(0x25473D),
            rgb(0xF0FDF7), rgb(0x93B8AB), rgb(0x173029), rgb(0x1B3A31));

    private static final Palette[] ALL = {AURORA, EMBER, VIOLET, MINT};

    private Themes() {
    }

    public static Palette byKey(String key) {
        if (key != null) {
            for (Palette palette : ALL) {
                if (palette.key().equals(key)) {
                    return palette;
                }
            }
        }
        return AURORA;
    }

    public static Palette byIndex(int index) {
        int normalized = Math.floorMod(index, ALL.length);
        return ALL[normalized];
    }

    public static int count() {
        return ALL.length;
    }

    public static Palette cycle(TrackerConfig config) {
        Palette current = byKey(config.theme);
        int next = 0;
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i] == current) {
                next = (i + 1) % ALL.length;
                break;
            }
        }
        config.theme = ALL[next].key();
        return ALL[next];
    }

    private static int rgb(int value) {
        return 0xFF000000 | value;
    }
}
