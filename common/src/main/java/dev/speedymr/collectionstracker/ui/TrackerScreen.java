package dev.speedymr.collectionstracker.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.speedymr.collectionstracker.CollectionTrackerClient;
import dev.speedymr.collectionstracker.CollectionTrackerClient.Status;
import dev.speedymr.collectionstracker.config.TrackerConfig;
import dev.speedymr.collectionstracker.data.CollectionCatalog;
import dev.speedymr.collectionstracker.data.CollectionCatalog.Category;
import dev.speedymr.collectionstracker.data.CollectionCatalog.CollectionDef;
import dev.speedymr.collectionstracker.data.CollectionCatalog.Tier;
import dev.speedymr.collectionstracker.data.SkyBlockProfiles;
import dev.speedymr.collectionstracker.ui.Themes.Palette;
import dev.speedymr.collectionstracker.util.Format;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Interactive Collections Tracker overlay. Everything is drawn on a fixed 560x340
 * virtual canvas which is scaled to fit the current GUI size, so the layout stays
 * legible at every resolution and GUI scale.
 */
public final class TrackerScreen extends Screen {
    private static final int VW = 560;
    private static final int VH = 340;
    private static final int FOOTER_Y = 316;

    // Collections tab geometry
    private static final int LIST_X = 22;
    private static final int LIST_Y = 122;
    private static final int LIST_W = 208;
    private static final int LIST_H = 176;
    private static final int ROW_H = 20;
    private static final int ROW_PITCH = 22;
    private static final int VISIBLE_ROWS = 8;

    // HUD tab geometry
    private static final int HUD_X = 24;
    private static final int HUD_W = 194;
    private static final int HUD_TRACK_X = 26;
    private static final int HUD_TRACK_W = 190;
    private static final int HUD_SCALE_Y = 236;
    private static final int HUD_OPACITY_Y = 262;

    // Preview pane geometry
    private static final int PREVIEW_X = 246;
    private static final int PREVIEW_Y = 78;
    private static final int PREVIEW_W = 292;
    private static final int PREVIEW_H = 228;

    // Data tab slider geometry
    private static final int DATA_POLL_Y = 218;
    private static final int DATA_WINDOW_Y = 218;

    private final CollectionTrackerClient client = CollectionTrackerClient.get();
    private final List<Region> regions = new ArrayList<>();

    private EditBox searchBox;
    private EditBox apiKeyBox;
    private int tab;
    private String searchQuery = "";
    private int categoryIndex = -1;
    private int listScroll;
    private boolean scrollInitialised;
    private String dragId;

    private record Region(String id, int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record PreviewLayout(float scale, float x, float y, float width, float height,
                                 float baseY, float maxOffsetX, float maxOffsetY) {
    }

    public TrackerScreen() {
        super(Component.literal("Collections Tracker"));
    }

    // ------------------------------------------------------------------
    // Widgets and coordinate transform
    // ------------------------------------------------------------------

    @Override
    protected void init() {
        TrackerConfig config = client.config();
        searchBox = new EditBox(this.font, 0, 0, 100, 16, Component.literal("Search collections"));
        searchBox.setHint(Component.literal("Search collections..."));
        searchBox.setMaxLength(48);
        searchBox.setValue(searchQuery);
        searchBox.setResponder(value -> {
            searchQuery = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
            listScroll = 0;
        });
        searchBox.setVisible(false);
        addRenderableWidget(searchBox);

        apiKeyBox = new EditBox(this.font, 0, 0, 100, 16, Component.literal("API key"));
        apiKeyBox.setHint(Component.literal("Paste your Hypixel API key..."));
        apiKeyBox.setMaxLength(128);
        apiKeyBox.setValue(config.apiKey);
        apiKeyBox.setVisible(false);
        addRenderableWidget(apiKeyBox);
    }

    private float uiScale() {
        return Math.max(0.3F, Math.min(1.0F, Math.min((width - 12.0F) / VW, (height - 12.0F) / VH)));
    }

    private float originX() {
        return (width - VW * uiScale()) / 2.0F;
    }

    private float originY() {
        return (height - VH * uiScale()) / 2.0F;
    }

    private double toVirtualX(double mouseX) {
        return (mouseX - originX()) / uiScale();
    }

    private double toVirtualY(double mouseY) {
        return (mouseY - originY()) / uiScale();
    }

    private void syncWidgets() {
        float scale = uiScale();
        float ox = originX();
        float oy = originY();
        layoutEdit(searchBox, LIST_X, 78, 210, 18, tab == 0, ox, oy, scale);
        layoutEdit(apiKeyBox, 24, 132, 306, 18, tab == 2, ox, oy, scale);
    }

    private static void layoutEdit(EditBox box, int vx, int vy, int vw, int vh, boolean visible, float ox, float oy, float scale) {
        if (box == null) {
            return;
        }
        if (!visible && box.isFocused()) {
            box.setFocused(false);
        }
        box.visible = visible;
        box.setX(Math.round(ox + vx * scale));
        box.setY(Math.round(oy + vy * scale));
        box.setWidth(Math.max(40, Math.round(vw * scale)));
        box.setHeight(Math.max(12, Math.round(vh * scale)));
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        Palette palette = Themes.byKey(client.config().theme);
        graphics.fillGradient(0, 0, w, h, 0xEE070D1A, 0xF40B1424);
        graphics.fillGradient(0, 0, w, Math.max(1, h / 3),
                HudRenderer.withAlpha(palette.accent(), 0.10), HudRenderer.withAlpha(palette.accent(), 0.0));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        regions.clear();
        float scale = uiScale();
        double vx = toVirtualX(mouseX);
        double vy = toVirtualY(mouseY);
        Palette palette = Themes.byKey(client.config().theme);

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(originX(), originY());
        pose.scale(scale, scale);

        drawWindow(graphics, palette, vx, vy);
        drawHeader(graphics, palette);
        drawTabs(graphics, palette, vx, vy);
        switch (tab) {
            case 0 -> drawCollectionsTab(graphics, palette, vx, vy);
            case 1 -> drawHudTab(graphics, palette, vx, vy);
            default -> drawDataTab(graphics, palette, vx, vy);
        }
        drawFooter(graphics, palette);

        pose.popMatrix();
        syncWidgets();
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void drawWindow(GuiGraphicsExtractor g, Palette p, double mx, double my) {
        // Shadow then chamfered frame and body.
        g.fill(5, 7, VW - 1, VH - 1, 0x66000000);
        HudRenderer.roundRect(g, 1, 1, VW - 2, VH - 2, p.border());
        HudRenderer.roundRect(g, 2, 2, VW - 4, VH - 4, 0xF40D1526);
        // Header wash
        g.fillGradient(3, 3, VW - 3, 44, 0xFF15253D, 0xF40D1526);
        g.fill(3, 44, VW - 3, 45, HudRenderer.withAlpha(p.border(), 0.9));
    }

    private void drawHeader(GuiGraphicsExtractor g, Palette p) {
        // Logo tile
        HudRenderer.roundRect(g, 14, 8, 24, 24, p.accent());
        HudRenderer.roundRect(g, 16, 10, 20, 20, p.panel());
        g.fill(20, 21, 23, 27, p.accent());
        g.fill(24, 17, 27, 27, p.accent());
        g.fill(28, 13, 31, 27, p.accentSecondary());

        g.text(font, "Collections Tracker", 46, 9, p.text(), true);
        g.text(font, "Hypixel SkyBlock collection analytics", 46, 21, p.textMuted(), true);

        TrackerConfig config = client.config();
        String status = statusTitle(client.status());
        int statusColor = statusTint(client.status(), p);
        int pillW = font.width(status) + 20;
        int pillX = VW - 14 - pillW;
        HudRenderer.roundRect(g, pillX, 9, pillW, 16, HudRenderer.withAlpha(p.panelAlt(), 0.95));
        g.fill(pillX + 7, 15, pillX + 12, 20, statusColor);
        g.text(font, status, pillX + 16, 13, statusColor, true);

        String profile = config.demoMode ? "Demo mode" : client.profileLabel();
        if (profile != null && !profile.isBlank()) {
            profile = HudRenderer.trim(font, profile, 180);
            g.text(font, profile, VW - 14 - font.width(profile), 27, p.textMuted(), true);
        }
    }

    private void drawTabs(GuiGraphicsExtractor g, Palette p, double mx, double my) {
        String[] labels = {"Collections", "HUD & Layout", "Data & API"};
        int tabW = 172;
        int gap = 8;
        int x0 = 14;
        int y = 48;
        for (int i = 0; i < labels.length; i++) {
            int x = x0 + i * (tabW + gap);
            boolean active = tab == i;
            boolean hov = inside(mx, my, x, y, tabW, 18);
            if (active) {
                HudRenderer.roundRect(g, x, y, tabW, 18, HudRenderer.withAlpha(p.accent(), 0.16));
                HudRenderer.roundRect(g, x, y + 16, tabW, 2, p.accent());
            } else if (hov) {
                HudRenderer.roundRect(g, x, y, tabW, 18, p.rowHover());
            }
            drawCentered(g, labels[i], x + tabW / 2, y + 5, active ? p.accent() : (hov ? p.text() : p.textMuted()));
            addRegion("tab:" + i, x, y, tabW, 18);
        }
    }

    private void drawFooter(GuiGraphicsExtractor g, Palette p) {
        g.fill(14, FOOTER_Y, VW - 14, FOOTER_Y + 1, HudRenderer.withAlpha(p.border(), 0.85));
        g.text(font, "Backspace / Esc closes - changes save automatically", 14, FOOTER_Y + 6, p.textMuted(), true);
        String right = "v1.0.0 - CC BY-SA 4.0";
        g.text(font, right, VW - 14 - font.width(right), FOOTER_Y + 6, p.textMuted(), true);
    }

    // ------------------------------------------------------------------
    // Collections tab
    // ------------------------------------------------------------------

    private void drawCollectionsTab(GuiGraphicsExtractor g, Palette p, double mx, double my) {
        drawPane(g, 14, 70, 226, 244, p);
        drawPane(g, 250, 70, 296, 244, p);

        CollectionCatalog catalog = client.catalog();
        List<Category> categories = catalog.categories();
        if (categoryIndex >= categories.size()) {
            categoryIndex = -1;
        }

        // Category cycle row
        String categoryLabel = categoryIndex < 0 ? "All categories" : categories.get(categoryIndex).name()
                + " (" + categories.get(categoryIndex).items().size() + ")";
        arrowButton(g, p, 22, 101, "<", "cat:prev", mx, my);
        arrowButton(g, p, 212, 101, ">", "cat:next", mx, my);
        int labelMax = 150;
        g.text(font, HudRenderer.trim(font, categoryLabel, labelMax), 22 + 10 + (168 - font.width(HudRenderer.trim(font, categoryLabel, labelMax))) / 2,
                105, p.text(), true);

        List<CollectionDef> filtered = filteredCollections(catalog, categories);
        if (!scrollInitialised) {
            scrollInitialised = true;
            String selectedId = client.selectedCollectionId();
            for (int i = 0; i < filtered.size(); i++) {
                if (filtered.get(i).id().equals(selectedId) && i >= VISIBLE_ROWS) {
                    listScroll = Math.min(i, Math.max(0, filtered.size() - VISIBLE_ROWS));
                    break;
                }
            }
        }
        int maxScroll = Math.max(0, filtered.size() - VISIBLE_ROWS);
        listScroll = Math.max(0, Math.min(maxScroll, listScroll));

        if (filtered.isEmpty()) {
            g.text(font, "No collections match your filters.", 22 + 8, LIST_Y + 20, p.textMuted(), true);
        }
        String selectedId = client.selectedCollectionId();
        for (int row = 0; row < VISIBLE_ROWS; row++) {
            int index = listScroll + row;
            if (index >= filtered.size()) {
                break;
            }
            CollectionDef def = filtered.get(index);
            int ry = LIST_Y + row * ROW_PITCH;
            boolean selected = def.id().equals(selectedId);
            boolean hov = inside(mx, my, LIST_X, ry, LIST_W, ROW_H);
            if (selected) {
                HudRenderer.roundRect(g, LIST_X, ry, LIST_W, ROW_H, p.rowHover());
                g.fill(LIST_X, ry + 3, LIST_X + 2, ry + ROW_H - 3, p.accent());
            } else if (hov) {
                HudRenderer.roundRect(g, LIST_X, ry, LIST_W, ROW_H, HudRenderer.withAlpha(p.rowHover(), 0.65));
            }
            g.fill(LIST_X + 8, ry + 8, LIST_X + 11, ry + 11, selected ? p.accent() : p.textMuted());
            String amount = Format.compact(client.amountFor(def.id()));
            g.text(font, amount, LIST_X + LIST_W - 7 - font.width(amount), ry + 6, selected ? p.accent() : p.textMuted(), true);
            int nameWidth = LIST_W - 14 - 14 - font.width(amount);
            g.text(font, HudRenderer.trim(font, def.name(), nameWidth), LIST_X + 16, ry + 6, p.text(), true);
            addRegion("collection:" + def.id(), LIST_X, ry, LIST_W, ROW_H);
        }

        // Scrollbar
        if (maxScroll > 0) {
            g.fill(234, LIST_Y, 237, LIST_Y + LIST_H, HudRenderer.withAlpha(p.barTrack(), 0.65));
            int thumbH = Math.max(16, Math.round(LIST_H * (VISIBLE_ROWS / (float) filtered.size())));
            int thumbY = LIST_Y + Math.round((LIST_H - thumbH) * (listScroll / (float) maxScroll));
            HudRenderer.roundRect(g, 234, thumbY, 3, thumbH, p.accent());
        }

        String count = (filtered.size() == catalog.collections().size() ? filtered.size() + " collections"
                : filtered.size() + " of " + catalog.collections().size() + " collections");
        g.text(font, count, 22, 302, p.textMuted(), true);
        g.text(font, "Click a row to track", 22 + 208 - font.width("Click a row to track"), 302,
                HudRenderer.withAlpha(p.textMuted(), 0.75), true);

        drawCollectionDetail(g, p, catalog, selectedId);
    }

    private List<CollectionDef> filteredCollections(CollectionCatalog catalog, List<Category> categories) {
        List<CollectionDef> result = new ArrayList<>();
        Iterable<CollectionDef> source = categoryIndex >= 0 && categoryIndex < categories.size()
                ? categories.get(categoryIndex).items() : catalog.collections();
        for (CollectionDef def : source) {
            if (searchQuery.isEmpty()
                    || def.name().toLowerCase(Locale.ROOT).contains(searchQuery)
                    || def.id().toLowerCase(Locale.ROOT).contains(searchQuery)
                    || def.categoryName().toLowerCase(Locale.ROOT).contains(searchQuery)) {
                result.add(def);
            }
        }
        return result;
    }

    private void drawCollectionDetail(GuiGraphicsExtractor g, Palette p, CollectionCatalog catalog, String selectedId) {
        CollectionDef def = catalog.find(selectedId);
        if (def == null) {
            g.text(font, "No collection selected.", 262, 84, p.textMuted(), true);
            return;
        }
        long value = client.amountFor(def.id());
        Tier next = def.nextTier(value);
        boolean maxed = next == null;
        int left = 262;
        int right = 534;
        int innerW = right - left;

        // Name and tier badge
        String tierLabel = maxed ? "MAXED" : Format.tier(def.tierReached(value)).toUpperCase(Locale.ROOT);
        int badgeW = font.width(tierLabel) + 12;
        int badgeColor = maxed ? p.positive() : p.accent();
        HudRenderer.roundRect(g, right - badgeW, 80, badgeW, 14, HudRenderer.withAlpha(badgeColor, 0.18));
        g.text(font, tierLabel, right - badgeW + 6, 83, badgeColor, true);
        g.text(font, HudRenderer.trim(font, def.name(), innerW - badgeW - 8), left, 83, p.text(), true);
        g.text(font, def.categoryName().toUpperCase(Locale.ROOT) + " - " + def.id(), left, 96, p.textMuted(), true);

        // Amount line
        String amountText = Format.number(value);
        g.text(font, amountText, left, 109, p.text(), true);
        String target = maxed ? "MAXED" : "/ " + Format.number(next.amountRequired());
        g.text(font, target, left + font.width(amountText) + 4, 109, p.textMuted(), true);
        String percent = Format.percent(def.progress(value));
        g.text(font, percent, right - font.width(percent), 109, badgeColor, true);

        // Progress bar
        int barY = 122;
        int barW = innerW;
        HudRenderer.roundRect(g, left, barY, barW, 6, p.barTrack());
        int filled = Math.round(barW * def.progress(value));
        if (filled > 0) {
            filled = Math.max(4, Math.min(barW, filled));
            HudRenderer.roundRect(g, left, barY, filled, 6, p.accent());
            g.fillGradient(left + 1, barY + 1, left + Math.max(2, filled - 1), barY + 5,
                    HudRenderer.withAlpha(p.accent(), 0.95), HudRenderer.withAlpha(p.accentSecondary(), 0.95));
            if (filled > 5) {
                g.fill(left + 2, barY + 1, left + filled - 2, barY + 2, 0x44FFFFFF);
            }
        }
        long current = def.currentThreshold(value);
        String leftLabel = "Tier " + Format.roman(def.tierReached(value)) + " - " + Format.compact(current);
        String rightLabel = maxed ? "Max tier" : "Tier " + Format.roman(next.tier()) + " - " + Format.compact(next.amountRequired());
        g.text(font, leftLabel, left, 131, p.textMuted(), true);
        g.text(font, rightLabel, right - font.width(rightLabel), 131, p.textMuted(), true);

        // Metric cards
        var engine = client.engine();
        double rate = engine.ratePerMinute();
        double xpRate = engine.xpPerMinute();
        long remaining = next == null ? 0L : Math.max(0L, next.amountRequired() - value);
        String[] labels = {"RATE", "SKYBLOCK XP / MIN", "ETA TO NEXT TIER", "REMAINING"};
        String[] values = {Format.rate(rate), "+" + Format.rate(xpRate),
                maxed ? "Complete" : Format.eta(engine.etaSeconds()), maxed ? "0" : Format.number(remaining)};
        int[] colors = {p.accent(), p.positive(), p.text(), p.text()};
        int cardW = 134;
        int cardH = 26;
        for (int i = 0; i < 4; i++) {
            int cx = left + (i % 2) * (cardW + 4);
            int cy = 144 + (i / 2) * (cardH + 4);
            HudRenderer.roundRect(g, cx, cy, cardW, cardH, HudRenderer.withAlpha(p.panelAlt(), 0.9));
            g.text(font, labels[i], cx + 6, cy + 4, p.textMuted(), true);
            g.text(font, values[i], cx + 6, cy + 13, colors[i], true);
        }

        // Next tier unlocks
        String heading;
        String countText;
        List<String> lines = new ArrayList<>();
        if (maxed) {
            heading = "COLLECTION COMPLETE";
            countText = def.tierReached(value) + " / " + def.maxTiers() + " tiers";
            lines.add("All collection tiers reached.");
            lines.add("Total SkyBlock XP from this collection: " + def.skyBlockXpAt(value));
        } else {
            heading = "TIER " + Format.roman(next.tier()) + " UNLOCKS";
            countText = def.tierReached(value) + " / " + def.maxTiers() + " tiers";
            if (next.unlocks().isEmpty()) {
                lines.add("No listed rewards for this tier.");
            } else {
                lines.addAll(next.unlocks());
            }
        }
        g.text(font, heading, left, 209, maxed ? p.positive() : p.accent(), true);
        g.text(font, countText, right - font.width(countText), 209, p.textMuted(), true);
        int y = 221;
        int maxLines = 8;
        for (int i = 0; i < Math.min(maxLines, lines.size()); i++) {
            String prefix = lines.get(i).startsWith("Total") || lines.get(i).startsWith("All ") ? "" : "- ";
            g.text(font, HudRenderer.trim(font, prefix + lines.get(i), innerW - 2), left, y, p.text(), true);
            y += 10;
        }
        if (lines.size() > maxLines) {
            g.text(font, "+" + (lines.size() - maxLines) + " more rewards", right - font.width("+" + (lines.size() - maxLines) + " more rewards"),
                    y, p.textMuted(), true);
        }
    }

    // ------------------------------------------------------------------
    // HUD & Layout tab
    // ------------------------------------------------------------------

    private void drawHudTab(GuiGraphicsExtractor g, Palette p, double mx, double my) {
        drawPane(g, 14, 70, 214, 244, p);
        drawPane(g, 238, 70, 308, 244, p);
        TrackerConfig config = client.config();

        // Visibility
        sectionLabel(g, "VISIBILITY", 24, 80, p);
        toggle(g, p, 22, 92, 96, "Enabled", config.hudEnabled, "toggle:hudEnabled", mx, my);
        toggle(g, p, 120, 92, 100, "Persistent", config.persistentHud, "toggle:persistent", mx, my);
        toggle(g, p, 22, 110, 96, "Only SkyBlock", config.onlySkyBlock, "toggle:onlySkyBlock", mx, my);
        toggle(g, p, 120, 110, 100, "Show profile", config.showProfile, "toggle:showProfile", mx, my);

        // Widgets
        sectionLabel(g, "WIDGETS", 24, 132, p);
        toggle(g, p, 22, 144, 96, "Rates", config.showRates, "toggle:showRates", mx, my);
        toggle(g, p, 120, 144, 100, "ETA", config.showEta, "toggle:showEta", mx, my);
        toggle(g, p, 22, 162, 96, "XP / min", config.showXpRate, "toggle:showXpRate", mx, my);
        toggle(g, p, 120, 162, 100, "Next reward", config.showNextReward, "toggle:showNextReward", mx, my);
        toggle(g, p, 22, 180, 96, "Sparkline", config.showSparkline, "toggle:showSparkline", mx, my);

        // Appearance
        sectionLabel(g, "APPEARANCE", 24, 202, p);
        Palette currentTheme = Themes.byKey(config.theme);
        arrowButton(g, p, 24, 213, "<", "theme:prev", mx, my);
        arrowButton(g, p, 198, 213, ">", "theme:next", mx, my);
        HudRenderer.roundRect(g, 46, 213, 150, 16, HudRenderer.withAlpha(p.panelAlt(), 0.9));
        g.fill(54, 219, 59, 224, currentTheme.accent());
        g.fill(60, 219, 65, 224, currentTheme.accentSecondary());
        String themeText = "Theme: " + currentTheme.label();
        g.text(font, themeText, 71, 217, p.text(), true);

        float scaleFraction = (config.hudScale - 0.65F) / (1.6F - 0.65F);
        slider(g, p, HUD_X, HUD_SCALE_Y, HUD_W, "HUD scale", String.format(Locale.ROOT, "%.2fx", config.hudScale),
                scaleFraction, "slider:hudScale", mx, my);
        float opacityFraction = (config.hudOpacity - 35) / (100.0F - 35.0F);
        slider(g, p, HUD_X, HUD_OPACITY_Y, HUD_W, "Opacity", config.hudOpacity + "%",
                opacityFraction, "slider:opacity", mx, my);

        button(g, p, 24, 286, 194, 18, "Reset HUD position", "hud:reset", mx, my, false);

        drawPreviewPane(g, p, config, mx, my);
    }

    private void drawPreviewPane(GuiGraphicsExtractor g, Palette p, TrackerConfig config, double mx, double my) {
        // Simulated in-game backdrop
        g.fillGradient(PREVIEW_X, PREVIEW_Y, PREVIEW_X + PREVIEW_W, PREVIEW_Y + PREVIEW_H, 0xFF16294A, 0xFF0A1220);
        int horizon = PREVIEW_Y + 150;
        g.fillGradient(PREVIEW_X, horizon, PREVIEW_X + PREVIEW_W, PREVIEW_Y + PREVIEW_H, 0xFF123236, 0xFF081614);
        g.fill(PREVIEW_X, horizon, PREVIEW_X + PREVIEW_W, horizon + 1, HudRenderer.withAlpha(p.accent(), 0.35));
        // A couple of soft accent shapes so the blur/opacity of the HUD is easy to judge.
        g.fillGradient(PREVIEW_X + 40, PREVIEW_Y + 30, PREVIEW_X + 200, PREVIEW_Y + 42,
                HudRenderer.withAlpha(p.accent(), 0.16), HudRenderer.withAlpha(p.accent(), 0.0));
        g.fillGradient(PREVIEW_X + 110, horizon + 14, PREVIEW_X + 280, horizon + 22,
                HudRenderer.withAlpha(p.accentSecondary(), 0.12), HudRenderer.withAlpha(p.accentSecondary(), 0.0));
        g.fillGradient(PREVIEW_X, PREVIEW_Y, PREVIEW_X + PREVIEW_W, PREVIEW_Y + 20, 0x99000000, 0x00000000);

        g.text(font, "LIVE PREVIEW - DRAG THE HUD TO MOVE IT", PREVIEW_X + 8, PREVIEW_Y + 6, p.textMuted(), true);

        PreviewLayout layout = previewLayout();
        // Faint framing around the draggable area
        frame(g, PREVIEW_X, PREVIEW_Y, PREVIEW_W, PREVIEW_H, HudRenderer.withAlpha(p.border(), 0.9));
        boolean hov = inside(mx, my, Math.round(layout.x()), Math.round(layout.y()),
                Math.round(layout.width()), Math.round(layout.height()));
        boolean dragging = "hud:move".equals(dragId);
        if (hov || dragging) {
            frame(g, Math.round(layout.x()) - 2, Math.round(layout.y()) - 2,
                    Math.round(layout.width()) + 4, Math.round(layout.height()) + 4,
                    HudRenderer.withAlpha(p.accent(), 0.85));
        }
        HudRenderer.drawPreview(g, font, layout.x(), layout.y(), layout.scale(), config.hudEnabled ? 1.0F : 0.45F);

        String footer;
        int footerColor;
        if (!config.hudEnabled) {
            footer = "HUD is disabled - enable it under Visibility";
            footerColor = p.warning();
        } else if (layout.scale() + 0.01F < config.hudScale) {
            footer = String.format(Locale.ROOT, "Preview scaled to %.2fx (in-game %.2fx)", layout.scale(), config.hudScale);
            footerColor = p.textMuted();
        } else {
            footer = "Position stored relative to the screen edges";
            footerColor = p.textMuted();
        }
        g.text(font, HudRenderer.trim(font, footer, PREVIEW_W - 16), PREVIEW_X + 8, PREVIEW_Y + PREVIEW_H - 14, footerColor, true);

        addRegion("hud:move", Math.round(layout.x()), Math.round(layout.y()),
                Math.round(layout.width()), Math.round(layout.height()));
    }

    private PreviewLayout previewLayout() {
        TrackerConfig config = client.config();
        float baseH = HudRenderer.previewHeight(font);
        float scale = HudRenderer.fitScale(config.hudScale, (int) Math.ceil(baseH), PREVIEW_W, PREVIEW_H - 16.0F);
        float w = HudRenderer.WIDTH * scale;
        float h = baseH * scale;
        float baseY = PREVIEW_Y + 16.0F;
        float maxOffX = Math.max(1.0F, PREVIEW_W - w);
        float maxOffY = Math.max(1.0F, (PREVIEW_H - 16.0F) - h);
        float x = PREVIEW_X + config.hudX * maxOffX;
        float y = baseY + config.hudY * maxOffY;
        return new PreviewLayout(scale, x, y, w, h, baseY, maxOffX, maxOffY);
    }

    // ------------------------------------------------------------------
    // Data & API tab
    // ------------------------------------------------------------------

    private void drawDataTab(GuiGraphicsExtractor g, Palette p, double mx, double my) {
        drawPane(g, 14, 70, 532, 244, p);
        TrackerConfig config = client.config();

        // Status card
        Status status = client.status();
        int tint = statusTint(status, p);
        HudRenderer.roundRect(g, 24, 78, 512, 34, HudRenderer.withAlpha(p.panelAlt(), 0.92));
        HudRenderer.roundRect(g, 32, 88, 8, 8, tint);
        g.text(font, statusTitle(status), 46, 85, p.text(), true);
        String statusDetail = client.apiStatus();
        g.text(font, HudRenderer.trim(font, statusDetail == null || statusDetail.isBlank() ? "No details yet." : statusDetail, 480),
                46, 97, status == Status.ERROR ? p.danger() : p.textMuted(), true);

        // API key
        sectionLabel(g, "HYPIXEL API KEY", 24, 120, p);
        String apiHint = "Create one at developer.hypixel.net";
        g.text(font, apiHint, 536 - font.width(apiHint), 120, p.textMuted(), true);
        button(g, p, 336, 132, 94, 18, "Save & Sync", "api:save", mx, my, true);
        button(g, p, 436, 132, 100, 18, "Refresh now", "api:refresh", mx, my, false);
        g.text(font, "Stored locally in config/collectionstracker.json and only sent to api.hypixel.net.",
                24, 154, p.textMuted(), true);

        // Profile
        sectionLabel(g, "SKYBLOCK PROFILE", 24, 168, p);
        sectionLabel(g, "MODE & SYNC", 288, 168, p);
        arrowButton(g, p, 24, 180, "<", "profile:prev", mx, my);
        arrowButton(g, p, 254, 180, ">", "profile:next", mx, my);
        HudRenderer.roundRect(g, 46, 180, 206, 18, HudRenderer.withAlpha(p.panelAlt(), 0.9));
        String profileLabel = HudRenderer.trim(font, profileCycleLabel(), 194);
        g.text(font, profileLabel, 46 + (206 - font.width(profileLabel)) / 2, 185, p.text(), true);
        String activeLine = "Active: " + client.profileLabel() + " - " + activeModeLabel();
        g.text(font, HudRenderer.trim(font, activeLine, 250), 24, 202, p.textMuted(), true);

        toggle(g, p, 288, 181, 122, "Co-op total", config.coopMode, "toggle:coop", mx, my);
        toggle(g, p, 412, 181, 124, "Demo mode", config.demoMode, "toggle:demo", mx, my);
        String modeHint = config.demoMode
                ? "Demo simulates live data for every collection without using your API key."
                : (config.coopMode ? "Co-op total sums every profile member's collection."
                : "Personal mode uses only your own collection totals.");
        g.text(font, HudRenderer.trim(font, modeHint, 248), 288, 202, p.textMuted(), true);

        // Sync sliders
        float pollFraction = (config.pollIntervalSeconds - 10) / (120.0F - 10.0F);
        slider(g, p, 24, DATA_POLL_Y, 250, "Poll interval", config.pollIntervalSeconds + "s",
                pollFraction, "slider:poll", mx, my);
        float windowFraction = (config.rateWindowSeconds - 30) / (600.0F - 30.0F);
        slider(g, p, 288, DATA_WINDOW_Y, 248, "Rate window", Format.duration(config.rateWindowSeconds),
                windowFraction, "slider:window", mx, my);

        // Catalog footer
        CollectionCatalog catalog = client.catalog();
        String catalogLine = "Catalog: " + client.catalogSource() + " - v" + catalog.version() + " - "
                + catalog.collections().size() + " collections";
        g.text(font, HudRenderer.trim(font, catalogLine, 392), 24, 251, p.textMuted(), true);
        button(g, p, 426, 246, 110, 18, "Refresh catalog", "catalog:refresh", mx, my, false);
        String catalogDetail;
        int detailColor = p.textMuted();
        if (!client.catalogError().isBlank()) {
            catalogDetail = "Last catalog error: " + client.catalogError();
            detailColor = p.warning();
        } else if (client.lastCatalogSuccessAt() > 0L) {
            catalogDetail = "Updated " + Format.ago(client.lastCatalogSuccessAt(), System.currentTimeMillis())
                    + " - live Hypixel resource data";
        } else {
            catalogDetail = "Bundled snapshot ships with the mod; live catalog refreshes automatically";
        }
        g.text(font, HudRenderer.trim(font, catalogDetail, 512), 24, 270, detailColor, true);

        String footer = "Config: config/collectionstracker.json  |  Version 1.0.0  |  License CC BY-SA 4.0  |  Data via Hypixel API";
        g.text(font, HudRenderer.trim(font, footer, 512), 24, 297, HudRenderer.withAlpha(p.textMuted(), 0.8), true);
    }

    // ------------------------------------------------------------------
    // Input handling
    // ------------------------------------------------------------------

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (apiKeyBox != null && apiKeyBox.isFocused()
                && (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
            applyApiKey();
            apiKeyBox.setFocused(false);
            return true;
        }
        if (super.keyPressed(event)) {
            return true;
        }
        if (event.key() == InputConstants.KEY_BACKSPACE) {
            onClose();
            return true;
        }
        return false;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        return super.charTyped(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() != 0) {
            return super.mouseClicked(event, doubleClick);
        }
        double vx = toVirtualX(event.x());
        double vy = toVirtualY(event.y());

        // Clicking an edit box should focus it and let vanilla handle cursor placement.
        if (searchBox != null && tab == 0 && inside(vx, vy, LIST_X, 78, 210, 18)) {
            searchBox.visible = true;
            apiKeyBox.visible = false;
            return super.mouseClicked(event, doubleClick);
        }
        if (apiKeyBox != null && tab == 2 && inside(vx, vy, 24, 132, 306, 18)) {
            apiKeyBox.visible = true;
            searchBox.visible = false;
            return super.mouseClicked(event, doubleClick);
        }

        // Clicked elsewhere: drop focus, and persist a pending API key edit.
        if (apiKeyBox != null && apiKeyBox.isFocused()) {
            apiKeyBox.setFocused(false);
            applyApiKey();
        }
        if (searchBox != null && searchBox.isFocused()) {
            searchBox.setFocused(false);
        }

        Region hit = findRegion(vx, vy);
        if (hit == null) {
            return false;
        }
        handleClick(hit.id(), vx, vy);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (dragId != null && event.button() == 0) {
            double vx = toVirtualX(event.x());
            double vy = toVirtualY(event.y());
            if ("hud:move".equals(dragId)) {
                movePreviewHud(vx, vy);
            } else {
                mutateSlider(dragId, vx);
            }
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragId != null) {
            dragId = null;
            client.configChanged();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        double vx = toVirtualX(mouseX);
        double vy = toVirtualY(mouseY);
        if (tab == 0 && inside(vx, vy, 22, LIST_Y, 220, LIST_H)) {
            int step = (int) Math.max(1.0D, Math.round(Math.abs(scrollY)));
            listScroll -= (int) Math.signum(scrollY) * step;
            CollectionCatalog catalog = client.catalog();
            List<CollectionDef> filtered = filteredCollections(catalog, catalog.categories());
            int maxScroll = Math.max(0, filtered.size() - VISIBLE_ROWS);
            listScroll = Math.max(0, Math.min(maxScroll, listScroll));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private Region findRegion(double vx, double vy) {
        for (int i = regions.size() - 1; i >= 0; i--) {
            Region region = regions.get(i);
            if (region.contains(vx, vy)) {
                return region;
            }
        }
        return null;
    }

    private void handleClick(String id, double vx, double vy) {
        TrackerConfig config = client.config();
        if (id.startsWith("tab:")) {
            tab = Integer.parseInt(id.substring(4));
            if (searchBox != null) {
                searchBox.setFocused(false);
            }
            if (apiKeyBox != null) {
                apiKeyBox.setFocused(false);
            }
            return;
        }
        if (id.startsWith("collection:")) {
            client.selectCollection(id.substring("collection:".length()));
            return;
        }
        switch (id) {
            case "cat:prev" -> cycleCategory(-1);
            case "cat:next" -> cycleCategory(1);
            case "theme:prev" -> cycleTheme(-1);
            case "theme:next" -> cycleTheme(1);
            case "hud:reset" -> {
                config.hudX = 0.012F;
                config.hudY = 0.12F;
                client.configChanged();
            }
            case "toggle:hudEnabled" -> flip(config, "hudEnabled");
            case "toggle:persistent" -> flip(config, "persistent");
            case "toggle:onlySkyBlock" -> flip(config, "onlySkyBlock");
            case "toggle:showProfile" -> flip(config, "showProfile");
            case "toggle:showRates" -> flip(config, "showRates");
            case "toggle:showEta" -> flip(config, "showEta");
            case "toggle:showXpRate" -> flip(config, "showXpRate");
            case "toggle:showNextReward" -> flip(config, "showNextReward");
            case "toggle:showSparkline" -> flip(config, "showSparkline");
            case "toggle:coop" -> {
                config.coopMode = !config.coopMode;
                client.configChanged();
            }
            case "toggle:demo" -> client.setDemoMode(!config.demoMode);
            case "profile:prev" -> client.cycleProfile(-1);
            case "profile:next" -> client.cycleProfile(1);
            case "api:save" -> applyApiKey();
            case "api:refresh" -> client.requestProfilesNow();
            case "catalog:refresh" -> client.refreshCatalogNow();
            case "hud:move" -> {
                PreviewLayout layout = previewLayout();
                dragAnchorX = vx - layout.x();
                dragAnchorY = vy - layout.y();
                dragId = "hud:move";
            }
            default -> {
                if (id.startsWith("slider:")) {
                    dragId = id;
                    mutateSlider(id, vx);
                }
            }
        }
    }

    private void flip(TrackerConfig config, String field) {
        switch (field) {
            case "hudEnabled" -> config.hudEnabled = !config.hudEnabled;
            case "persistent" -> config.persistentHud = !config.persistentHud;
            case "onlySkyBlock" -> config.onlySkyBlock = !config.onlySkyBlock;
            case "showProfile" -> config.showProfile = !config.showProfile;
            case "showRates" -> config.showRates = !config.showRates;
            case "showEta" -> config.showEta = !config.showEta;
            case "showXpRate" -> config.showXpRate = !config.showXpRate;
            case "showNextReward" -> config.showNextReward = !config.showNextReward;
            case "showSparkline" -> config.showSparkline = !config.showSparkline;
            default -> {
                return;
            }
        }
        client.configChanged();
    }

    private void cycleCategory(int direction) {
        int count = client.catalog().categories().size() + 1;
        int current = categoryIndex + 1;
        int next = Math.floorMod(current + direction, count);
        categoryIndex = next - 1;
        listScroll = 0;
    }

    private void cycleTheme(int direction) {
        TrackerConfig config = client.config();
        int index = 0;
        for (int i = 0; i < Themes.count(); i++) {
            if (Themes.byIndex(i).key().equals(config.theme)) {
                index = i;
                break;
            }
        }
        int next = Math.floorMod(index + direction, Themes.count());
        config.theme = Themes.byIndex(next).key();
        client.configChanged();
    }

    private void applyApiKey() {
        if (apiKeyBox == null) {
            return;
        }
        String value = apiKeyBox.getValue() == null ? "" : apiKeyBox.getValue().trim();
        if (!value.equals(client.config().apiKey)) {
            client.setApiKey(value);
        } else if (!value.isEmpty()) {
            client.requestProfilesNow();
        }
    }

    @Override
    public void onClose() {
        if (apiKeyBox != null) {
            String value = apiKeyBox.getValue() == null ? "" : apiKeyBox.getValue().trim();
            if (!value.equals(client.config().apiKey)) {
                client.setApiKey(value);
            }
        }
        super.onClose();
    }

    private void movePreviewHud(double vx, double vy) {
        PreviewLayout layout = previewLayout();
        TrackerConfig config = client.config();
        // Drag offset: keep the cursor at the same spot inside the HUD while dragging.
        // dragAnchor is stored in virtual coordinates relative to the HUD's top-left corner.
        double newX = clamp01((vx - dragAnchorX) / layout.maxOffsetX());
        double newY = clamp01((vy - dragAnchorY) / layout.maxOffsetY());
        config.hudX = (float) newX;
        config.hudY = (float) newY;
    }

    private double dragAnchorX;
    private double dragAnchorY;

    private void mutateSlider(String id, double vx) {
        TrackerConfig config = client.config();
        switch (id) {
            case "slider:hudScale" -> {
                double fraction = clamp01((vx - HUD_TRACK_X) / HUD_TRACK_W);
                config.hudScale = (float) (0.65D + fraction * (1.6D - 0.65D));
            }
            case "slider:opacity" -> {
                double fraction = clamp01((vx - HUD_TRACK_X) / HUD_TRACK_W);
                config.hudOpacity = (int) Math.round(35 + fraction * (100 - 35));
            }
            case "slider:poll" -> {
                double fraction = clamp01((vx - 26) / 246.0D);
                int value = (int) Math.round(10 + fraction * (120 - 10));
                value = Math.round(value / 5.0F) * 5;
                config.pollIntervalSeconds = Math.max(10, Math.min(120, value));
            }
            case "slider:window" -> {
                double fraction = clamp01((vx - 290) / 244.0D);
                int value = (int) Math.round(30 + fraction * (600 - 30));
                value = Math.round(value / 15.0F) * 15;
                config.rateWindowSeconds = Math.max(30, Math.min(600, value));
            }
            default -> {
            }
        }
    }

    private static double clamp01(double value) {
        return Math.max(0.0D, Math.min(1.0D, value));
    }

    // ------------------------------------------------------------------
    // Small drawing helpers
    // ------------------------------------------------------------------

    private void drawPane(GuiGraphicsExtractor g, int x, int y, int w, int h, Palette p) {
        HudRenderer.roundRect(g, x, y, w, h, HudRenderer.withAlpha(p.border(), 0.9));
        HudRenderer.roundRect(g, x + 1, y + 1, w - 2, h - 2, HudRenderer.withAlpha(p.panel(), 0.88));
    }

    private void sectionLabel(GuiGraphicsExtractor g, String text, int x, int y, Palette p) {
        g.text(font, text, x, y, HudRenderer.withAlpha(p.accent(), 0.85), true);
    }

    private void drawCentered(GuiGraphicsExtractor g, String text, int centerX, int y, int color) {
        g.text(font, text, centerX - font.width(text) / 2, y, color, true);
    }

    private void addRegion(String id, int x, int y, int w, int h) {
        regions.add(new Region(id, x, y, w, h));
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static void frame(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y + 1, x + 1, y + h - 1, color);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    private void button(GuiGraphicsExtractor g, Palette p, int x, int y, int w, int h,
                        String label, String id, double mx, double my, boolean primary) {
        boolean hov = inside(mx, my, x, y, w, h);
        if (primary) {
            int base = hov ? p.accentSecondary() : p.accent();
            HudRenderer.roundRect(g, x, y, w, h, HudRenderer.withAlpha(base, 0.95));
            if (hov) {
                g.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1,
                        HudRenderer.withAlpha(p.accent(), 0.6), HudRenderer.withAlpha(p.accentSecondary(), 0.9));
            }
            drawCentered(g, label, x + w / 2, y + (h - 8) / 2, 0xFF071018);
        } else {
            HudRenderer.roundRect(g, x, y, w, h, hov ? p.rowHover() : HudRenderer.withAlpha(p.panelAlt(), 0.92));
            frame(g, x, y, w, h, HudRenderer.withAlpha(hov ? p.accent() : p.border(), 0.95));
            drawCentered(g, label, x + w / 2, y + (h - 8) / 2, hov ? p.accent() : p.text());
        }
        addRegion(id, x, y, w, h);
    }

    private void arrowButton(GuiGraphicsExtractor g, Palette p, int x, int y, String label, String id, double mx, double my) {
        boolean hov = inside(mx, my, x, y, 20, 16) || inside(mx, my, x, y, 20, 18);
        int h = y == 180 ? 18 : 16;
        HudRenderer.roundRect(g, x, y, 20, h, hov ? p.rowHover() : HudRenderer.withAlpha(p.panelAlt(), 0.92));
        frame(g, x, y, 20, h, HudRenderer.withAlpha(hov ? p.accent() : p.border(), 0.95));
        drawCentered(g, label, x + 10, y + (h - 8) / 2, hov ? p.accent() : p.text());
        addRegion(id, x, y, 20, h);
    }

    private void toggle(GuiGraphicsExtractor g, Palette p, int x, int y, int w, String label,
                        boolean value, String id, double mx, double my) {
        boolean hov = inside(mx, my, x, y, w, 16);
        if (hov) {
            HudRenderer.roundRect(g, x, y, w, 16, HudRenderer.withAlpha(p.rowHover(), 0.8));
        }
        int sx = x + 2;
        int sy = y + 3;
        HudRenderer.roundRect(g, sx, sy, 18, 10,
                value ? HudRenderer.withAlpha(p.accent(), 0.9) : HudRenderer.withAlpha(p.barTrack(), 1.0));
        int kx = value ? sx + 10 : sx + 2;
        HudRenderer.roundRect(g, kx, sy + 2, 6, 6, value ? 0xFF071018 : p.textMuted());
        g.text(font, label, x + 24, y + 4, value ? p.text() : p.textMuted(), true);
        addRegion(id, x, y, w, 16);
    }

    private void slider(GuiGraphicsExtractor g, Palette p, int x, int y, int w, String label, String valueText,
                        float fraction, String id, double mx, double my) {
        g.text(font, label, x, y, p.textMuted(), true);
        g.text(font, valueText, x + w - font.width(valueText), y, p.text(), true);
        int tx = x + 2;
        int tw = w - 4;
        int ty = y + 11;
        boolean active = id.equals(dragId);
        boolean hov = inside(mx, my, tx - 4, ty - 6, tw + 8, 22);
        HudRenderer.roundRect(g, tx, ty, tw, 4, p.barTrack());
        float clamped = Math.max(0.0F, Math.min(1.0F, fraction));
        int filled = Math.round(tw * clamped);
        if (filled > 0) {
            HudRenderer.roundRect(g, tx, ty, Math.max(4, filled), 4, p.accent());
        }
        int kx = tx + Math.round(tw * clamped);
        HudRenderer.roundRect(g, kx - 3, ty - 3, 6, 10, (hov || active) ? p.text() : p.accent());
        addRegion(id, tx - 4, ty - 6, tw + 8, 20);
    }

    // ------------------------------------------------------------------
    // Text/label helpers
    // ------------------------------------------------------------------

    private String profileCycleLabel() {
        TrackerConfig config = client.config();
        if (config.demoMode) {
            return "Demo Profile";
        }
        SkyBlockProfiles profiles = client.profiles();
        if (profiles.isEmpty()) {
            return config.apiKey.isBlank() ? "No profiles loaded" : "Fetching profiles...";
        }
        SkyBlockProfiles.Profile selected = profiles.resolve(config.selectedProfileId);
        if (config.selectedProfileId == null || config.selectedProfileId.isBlank()) {
            return "Auto - " + (selected == null ? "none" : selected.displayName());
        }
        return selected == null ? "Auto" : selected.displayName();
    }

    private String activeModeLabel() {
        if (client.config().demoMode) {
            return "simulated";
        }
        String mode = client.config().coopMode ? "co-op total" : "personal";
        return client.activeProfile() != null && client.activeProfile().isCoop() ? mode + " (co-op profile)" : mode;
    }

    private static String statusTitle(Status status) {
        if (status == null) {
            return "Idle";
        }
        return switch (status) {
            case NEEDS_KEY -> "API key required";
            case WAITING -> "Waiting for SkyBlock";
            case LOADING -> "Fetching profiles...";
            case CONNECTED -> "Connected to Hypixel";
            case ERROR -> "Sync problem";
            case DEMO -> "Demo mode active";
        };
    }

    private static int statusTint(Status status, Palette p) {
        if (status == null) {
            return p.textMuted();
        }
        return switch (status) {
            case CONNECTED -> p.positive();
            case DEMO, NEEDS_KEY -> p.warning();
            case ERROR -> p.danger();
            case LOADING -> p.accent();
            case WAITING -> p.textMuted();
        };
    }
}
