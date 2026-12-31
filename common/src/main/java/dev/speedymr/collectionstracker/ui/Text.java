package dev.speedymr.collectionstracker.ui;

import dev.speedymr.collectionstracker.CollectionsTracker;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/**
 * Text helpers that draw with the bundled UI typeface (Barlow Semi Condensed,
 * SIL Open Font License) instead of the vanilla Minecraft font. The font is
 * registered as a normal resource-pack font at assets/collectionstracker/font/ui.json
 * and selected through the component style, so Minecraft's own font atlas cache
 * handles sizing, mipmapping and scaling.
 */
public final class Text {
    public static final Identifier FONT_ID = Identifier.fromNamespaceAndPath(CollectionsTracker.MOD_ID, "ui");
    private static final FontDescription DESCRIPTION = new FontDescription.Resource(FONT_ID);
    private static final Style STYLE = Style.EMPTY.withFont(DESCRIPTION);

    private Text() {
    }

    public static Component component(String text) {
        return Component.literal(text == null ? "" : text).withStyle(STYLE);
    }

    public static int width(Font font, String text) {
        if (font == null || text == null || text.isEmpty()) {
            return 0;
        }
        return font.width(component(text));
    }

    /** Draws text using the bundled font. {@code y} is the top of the line box, matching vanilla text calls. */
    public static void draw(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color, boolean shadow) {
        if (g == null || font == null || text == null || text.isEmpty()) {
            return;
        }
        g.text(font, component(text), x, y, color, shadow);
    }

    public static void drawCentered(GuiGraphicsExtractor g, Font font, String text, int centerX, int y, int color, boolean shadow) {
        draw(g, font, text, centerX - width(font, text) / 2, y, color, shadow);
    }

    public static void drawRight(GuiGraphicsExtractor g, Font font, String text, int rightX, int y, int color, boolean shadow) {
        draw(g, font, text, rightX - width(font, text), y, color, shadow);
    }

    public static String trim(Font font, String text, int maxWidth) {
        if (text == null) {
            return "";
        }
        if (maxWidth <= 0) {
            return "";
        }
        if (width(font, text) <= maxWidth) {
            return text;
        }
        String dots = "...";
        int dotsWidth = width(font, dots);
        if (dotsWidth >= maxWidth) {
            return fit(font, text, maxWidth);
        }
        return fit(font, text, maxWidth - dotsWidth) + dots;
    }

    private static String fit(Font font, String text, int maxWidth) {
        int low = 0;
        int high = text.length();
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (width(font, text.substring(0, mid)) <= maxWidth) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return text.substring(0, low);
    }
}
