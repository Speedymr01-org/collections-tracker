package dev.speedymr.collectionstracker.ui;

import dev.speedymr.collectionstracker.CollectionTrackerClient;
import dev.speedymr.collectionstracker.CollectionTrackerClient.Status;
import dev.speedymr.collectionstracker.CollectionsTracker;
import dev.speedymr.collectionstracker.compat.McCompat;
import dev.speedymr.collectionstracker.config.TrackerConfig;
import dev.speedymr.collectionstracker.data.CollectionCatalog.CollectionDef;
import dev.speedymr.collectionstracker.data.CollectionCatalog.Tier;
import dev.speedymr.collectionstracker.data.SkyBlockProfiles;
import dev.speedymr.collectionstracker.logic.TrackerEngine;
import dev.speedymr.collectionstracker.logic.TrackerEngine.Sample;
import dev.speedymr.collectionstracker.ui.Themes.Palette;
import dev.speedymr.collectionstracker.util.Format;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws the persistent HUD (and the interactive preview used by the configuration
 * screen) with the Minecraft 26.1 state-extraction GUI pipeline.
 */
public final class HudRenderer {
    public static final int WIDTH = 252;
    private static final int PAD = 12;
    private static final int RIGHT = WIDTH - PAD;

    private HudRenderer() {
    }

    private record HudModel(
            boolean empty,
            boolean synthetic,
            CollectionDef def,
            long amount,
            double rate,
            double xpRate,
            double eta,
            double progress,
            long nextRequired,
            long remaining,
            List<Sample> samples,
            int windowSeconds,
            String profileLabel,
            Status status,
            String statusShort,
            String emptyTitle,
            String emptyBody,
            String emptyHint
    ) {
    }

    // ------------------------------------------------------------------
    // Entry points
    // ------------------------------------------------------------------

    /** Fabric/Forge HUD layer callback. Never throws, so a bad response cannot crash the HUD. */
    public static void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null || minecraft.options == null || McCompat.isHudHidden(minecraft)) {
                return;
            }
            CollectionTrackerClient client = CollectionTrackerClient.get();
            TrackerConfig config = client.config();
            if (!config.hudEnabled) {
                return;
            }
            if (!config.persistentHud && McCompat.screen(minecraft) != null) {
                return;
            }
            if (config.onlySkyBlock && !config.demoMode && !client.onSkyBlock()) {
                return;
            }
            HudModel model = buildModel(client, false);
            int baseHeight = heightFor(minecraft.font, model, config);
            int guiWidth = graphics.guiWidth();
            int guiHeight = graphics.guiHeight();
            if (guiWidth <= 0 || guiHeight <= 0) {
                return;
            }
            float scale = effectiveScale(config.hudScale, baseHeight, guiWidth, guiHeight, 8.0F);
            float panelWidth = WIDTH * scale;
            float panelHeight = baseHeight * scale;
            float x = config.hudX * Math.max(0.0F, guiWidth - panelWidth);
            float y = config.hudY * Math.max(0.0F, guiHeight - panelHeight);
            drawPanel(graphics, minecraft.font, client, config, model, x, y, scale, 1.0F);
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.warn("HUD render failed", exception);
        }
    }

    /** Base (unscaled) height of the HUD as it would be drawn in preview mode. */
    public static int previewHeight(Font font) {
        CollectionTrackerClient client = CollectionTrackerClient.get();
        return heightFor(font, buildModel(client, true), client.config());
    }

    /** Base width divided by scale is handled by the caller; returns the effective preview scale. */
    public static float fitScale(float requestedScale, int baseHeight, float availableWidth, float availableHeight) {
        return effectiveScale(requestedScale, baseHeight, (int) availableWidth, (int) availableHeight, 8.0F);
    }

    /** Draws the HUD onto the configuration screen's preview pane. */
    public static void drawPreview(GuiGraphicsExtractor graphics, Font font, float x, float y, float scale, float alphaMultiplier) {
        CollectionTrackerClient client = CollectionTrackerClient.get();
        TrackerConfig config = client.config();
        HudModel model = buildModel(client, true);
        drawPanel(graphics, font, client, config, model, x, y, scale, alphaMultiplier);
    }

    // ------------------------------------------------------------------
    // Model construction
    // ------------------------------------------------------------------

    private static HudModel buildModel(CollectionTrackerClient client, boolean preview) {
        TrackerConfig config = client.config();
        CollectionDef def = client.trackedCollection();
        boolean hasData = client.hasTrackedData();

        if (!hasData && preview && def != null) {
            return buildSyntheticModel(def, config.rateWindowSeconds);
        }
        if (!hasData || def == null) {
            return buildEmptyModel(client);
        }

        TrackerEngine engine = client.engine();
        long amount = Math.max(0L, engine.hasObservation() ? engine.amount() : client.amountFor(def.id()));
        Tier next = def.nextTier(amount);
        long nextRequired = next != null ? next.amountRequired() : lastThreshold(def);
        long remaining = next == null ? 0L : Math.max(0L, next.amountRequired() - amount);
        return new HudModel(
                false,
                false,
                def,
                amount,
                engine.ratePerMinute(),
                engine.xpPerMinute(),
                engine.etaSeconds(),
                def.progress(amount),
                nextRequired,
                remaining,
                engine.history(),
                engine.rateWindowSeconds(),
                client.profileLabel(),
                client.status(),
                statusShort(client.status()),
                "",
                "",
                ""
        );
    }

    private static HudModel buildEmptyModel(CollectionTrackerClient client) {
        Status status = client.status();
        String title;
        String body = client.apiStatus();
        String hint = "Press Backspace to open settings";
        if (status == Status.AUTHENTICATING) {
            title = "Signing in to Hypixel proxy";
            hint = "Using your Minecraft account key pair";
        } else if (status == Status.ERROR) {
            title = "Could not sync your profile";
            hint = "Press Backspace to review the connection status";
        } else if (status == Status.LOADING) {
            title = "Syncing your profile";
            hint = "This only takes a moment";
        } else if (status == Status.WAITING) {
            title = "Collections Tracker is ready";
        } else {
            title = "Collections Tracker";
        }
        return new HudModel(true, false, null, 0L, 0.0D, 0.0D, -1.0D, 0.0D, 0L, 0L,
                List.of(), Math.max(30, client.config().rateWindowSeconds), "", status, statusShort(status),
                title, body == null ? "" : body, hint);
    }

    private static HudModel buildSyntheticModel(CollectionDef def, int windowSeconds) {
        List<Tier> tiers = def.tiers();
        long amount;
        long nextRequired;
        if (tiers.isEmpty()) {
            amount = 0L;
            nextRequired = 1000L;
        } else {
            int targetIndex = tiers.size() > 1 ? Math.floorMod(def.id().hashCode(), tiers.size() - 1) : 0;
            long low = targetIndex == 0 ? 0L : tiers.get(targetIndex - 1).amountRequired();
            long high = tiers.get(targetIndex).amountRequired();
            amount = low + (long) ((high - low) * 0.62D);
            nextRequired = high;
        }
        Tier next = def.nextTier(amount);
        long remaining = next == null ? 0L : Math.max(1L, next.amountRequired() - amount);
        double rate = Math.max(45.0D, remaining / 3.0D); // roughly a 3 minute walk to the next tier
        double xpRate = 0.0D;
        if (next != null && next.skyBlockXp() > 0L) {
            xpRate = rate * next.skyBlockXp() / remaining;
        }
        int count = 32;
        List<Sample> samples = new ArrayList<>(count);
        long now = System.currentTimeMillis();
        int window = Math.max(30, windowSeconds);
        long startAmount = Math.max(0L, amount - (long) (rate * window / 60.0D));
        for (int i = 0; i < count; i++) {
            double f = i / (double) (count - 1);
            double eased = f + Math.sin(f * Math.PI * 3.0D) * 0.035D * (1.0D - f);
            eased = Math.max(0.0D, Math.min(1.0D, eased));
            long value = startAmount + Math.round((amount - startAmount) * eased);
            value = Math.max(startAmount, Math.min(amount, value));
            samples.add(new Sample(now - (long) ((1.0D - f) * window * 1000.0D), value));
        }
        samples.set(samples.size() - 1, new Sample(now, amount));
        return new HudModel(
                false,
                true,
                def,
                amount,
                rate,
                xpRate,
                remaining / (rate / 60.0D),
                def.progress(amount),
                nextRequired,
                remaining,
                samples,
                window,
                "Preview Profile",
                Status.DEMO,
                "Preview",
                "",
                "",
                ""
        );
    }

    // ------------------------------------------------------------------
    // Layout / measurement
    // ------------------------------------------------------------------

    private static long lastThreshold(CollectionDef def) {
        List<Tier> tiers = def.tiers();
        return tiers.isEmpty() ? 0L : tiers.get(tiers.size() - 1).amountRequired();
    }

    private static int heightFor(Font font, HudModel model, TrackerConfig config) {
        if (model.empty()) {
            return 66;
        }
        int y = 0;
        boolean details = config.showRates || config.showEta || config.showXpRate || config.showNextReward;
        y = details ? 61 : 55;
        if (config.showRates) {
            y += 12;
        }
        if (config.showEta) {
            y += 12;
        }
        if (config.showXpRate) {
            y += 12;
        }
        if (config.showNextReward) {
            y += 23;
        }
        if (config.showSparkline) {
            y += 34;
        }
        if (config.showProfile) {
            y += 24;
        } else {
            y += 10;
        }
        return y;
    }

    private static float effectiveScale(float requestedScale, int baseHeight, int availableWidth, int availableHeight, float margin) {
        float scale = Math.max(0.4F, Math.min(1.6F, requestedScale));
        float maxWidth = Math.max(60.0F, availableWidth - margin);
        float maxHeight = Math.max(40.0F, availableHeight - margin);
        scale = Math.min(scale, maxWidth / WIDTH);
        scale = Math.min(scale, maxHeight / Math.max(1, baseHeight));
        return Math.max(0.35F, scale);
    }

    // ------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------

    private static void drawPanel(GuiGraphicsExtractor g, Font font, CollectionTrackerClient client, TrackerConfig config,
                                  HudModel model, float x, float y, float scale, float alphaMultiplier) {
        int baseHeight = heightFor(font, model, config);
        Palette palette = Themes.byKey(config.theme);
        float opacity = Math.max(0.0F, Math.min(1.0F, config.hudOpacity / 100.0F * alphaMultiplier));
        if (opacity <= 0.01F) {
            return;
        }

        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(scale, scale);

        // Soft drop shadow, chamfered outer border and translucent panel body.
        g.fill(2, 3, WIDTH + 2, baseHeight + 3, withAlpha(0xFF000000, 0.35D * opacity));
        roundRect(g, 0, 0, WIDTH, baseHeight, withAlpha(palette.border(), 0.85D * opacity));
        roundRect(g, 1, 1, WIDTH - 2, baseHeight - 2, withAlpha(palette.panel(), 0.94D * opacity));
        // Accent hairline along the top edge.
        g.fillGradient(3, 1, WIDTH - 3, 3,
                withAlpha(palette.accent(), 0.95D * opacity),
                withAlpha(palette.accentSecondary(), 0.95D * opacity));

        if (model.empty()) {
            drawEmpty(g, font, model, palette, opacity);
        } else {
            drawRich(g, font, model, config, palette, opacity);
        }
        pose.popMatrix();
    }

    private static void drawEmpty(GuiGraphicsExtractor g, Font font, HudModel model, Palette palette, float opacity) {
        // Header
        g.fill(PAD, 12, PAD + 4, 16, palette.accent());
        g.text(font, "COLLECTIONS TRACKER", PAD + 8, 10, withAlpha(palette.textMuted(), 0.95D), true);
        String tag = "SETUP";
        g.text(font, tag, RIGHT - font.width(tag), 10, withAlpha(palette.warning(), 0.95D), true);

        g.text(font, trim(font, model.emptyTitle(), RIGHT - PAD), PAD, 25, palette.text(), true);
        g.text(font, trim(font, model.emptyBody(), RIGHT - PAD), PAD, 38, palette.textMuted(), true);
        g.text(font, trim(font, model.emptyHint(), RIGHT - PAD), PAD, 50, palette.accent(), true);
    }

    private static void drawRich(GuiGraphicsExtractor g, Font font, HudModel model, TrackerConfig config,
                                 Palette palette, float opacity) {
        CollectionDef def = model.def();
        Tier next = def.nextTier(model.amount());
        boolean maxed = next == null;

        // Header: label on the left, category on the right.
        g.fill(PAD, 12, PAD + 4, 16, palette.accent());
        g.text(font, "COLLECTIONS TRACKER", PAD + 8, 10, withAlpha(palette.textMuted(), 0.95D), true);
        String category = def.categoryName().toUpperCase(java.util.Locale.ROOT);
        g.text(font, category, RIGHT - font.width(category), 10, withAlpha(palette.textMuted(), 0.85D), true);

        // Collection title + tier badge.
        String tierLabel = maxed ? "MAXED" : Format.tier(def.tierReached(model.amount())).toUpperCase(java.util.Locale.ROOT);
        int badgeWidth = font.width(tierLabel) + 10;
        int badgeColor = maxed ? palette.positive() : palette.accent();
        roundRect(g, RIGHT - badgeWidth, 20, badgeWidth, 13, withAlpha(badgeColor, 0.20D));
        g.text(font, tierLabel, RIGHT - badgeWidth + 5, 23, badgeColor, true);
        String title = trim(font, def.name(), RIGHT - PAD - badgeWidth - 8);
        g.text(font, title, PAD, 23, palette.text(), true);

        // Amount line: current / target and percentage.
        String amountText = Format.number(model.amount());
        String targetText = maxed ? "MAXED" : "/ " + Format.compact(next.amountRequired());
        g.text(font, amountText, PAD, 36, palette.text(), true);
        g.text(font, targetText, PAD + font.width(amountText) + 4, 36, palette.textMuted(), true);
        String percent = Format.percent((float) model.progress());
        g.text(font, percent, RIGHT - font.width(percent), 36, badgeColor, true);

        // Progress bar.
        int barY = 49;
        int barHeight = 6;
        roundRect(g, PAD, barY, RIGHT - PAD, barHeight, withAlpha(palette.barTrack(), 0.95D));
        float progress = Math.max(0.0F, Math.min(1.0F, (float) model.progress()));
        int filled = Math.round((RIGHT - PAD) * progress);
        if (filled > 0) {
            filled = Math.max(4, Math.min(RIGHT - PAD, filled));
            roundRect(g, PAD, barY, filled, barHeight, palette.accent());
            g.fillGradient(PAD + 1, barY + 1, PAD + Math.max(2, filled - 1), barY + barHeight - 1,
                    withAlpha(palette.accent(), 0.95D), withAlpha(palette.accentSecondary(), 0.95D));
            if (filled > 5) {
                g.fill(PAD + 2, barY + 1, PAD + filled - 2, barY + 2, withAlpha(0xFFFFFFFF, 0.28D));
            }
        }
        // Subtle tick marks where the progress starts and ends.
        g.fill(PAD, barY - 1, PAD + 1, barY + barHeight + 1, withAlpha(palette.textMuted(), 0.25D * opacity + 0.15D));
        g.fill(RIGHT - 1, barY - 1, RIGHT, barY + barHeight + 1, withAlpha(palette.textMuted(), 0.25D * opacity + 0.15D));

        boolean details = config.showRates || config.showEta || config.showXpRate || config.showNextReward;
        int cursor = details ? 61 : 55;

        // Rate, ETA and SkyBlock XP rows.
        if (config.showRates) {
            drawDetailRow(g, font, "Rate", Format.rate(model.rate()), palette.accent(), cursor, palette);
            cursor += 12;
        }
        if (config.showEta) {
            String eta = maxed ? "Complete" : (model.eta() < 0.0D ? "--" : Format.eta(model.eta()));
            drawDetailRow(g, font, "ETA to next tier", eta, palette.text(), cursor, palette);
            cursor += 12;
        }
        if (config.showXpRate) {
            String xp = "+" + Format.rate(model.xpRate());
            drawDetailRow(g, font, "SkyBlock XP / min", xp, palette.positive(), cursor, palette);
            cursor += 12;
        }
        if (config.showNextReward) {
            String heading;
            String line;
            int headingColor;
            if (maxed) {
                heading = "COLLECTION MAXED";
                line = "All " + def.tiers().size() + " tiers reached";
                headingColor = palette.positive();
            } else {
                heading = "NEXT UNLOCK - TIER " + Format.roman(next.tier());
                List<String> unlocks = next.unlocks();
                if (unlocks.isEmpty()) {
                    line = "No listed rewards for this tier";
                } else {
                    line = unlocks.get(0);
                    if (unlocks.size() > 1) {
                        line = line + "  (+" + (unlocks.size() - 1) + " more)";
                    }
                }
                headingColor = palette.accent();
            }
            g.text(font, heading, PAD, cursor, headingColor, true);
            cursor += 11;
            g.text(font, trim(font, line, RIGHT - PAD), PAD, cursor, palette.text(), true);
            cursor += 12;
        }

        if (config.showSparkline) {
            cursor += 3;
            drawSparkline(g, font, model, palette, PAD, cursor, RIGHT - PAD, 28, opacity);
            cursor += 28 + 3;
        }

        if (config.showProfile) {
            g.fill(PAD, cursor, RIGHT, cursor + 1, withAlpha(palette.border(), 0.80D * opacity));
            String statusText = model.statusShort();
            int statusColor = statusColor(model.status(), palette);
            int statusWidth = font.width(statusText) + 9;
            int statusX = RIGHT - statusWidth;
            g.fill(statusX, cursor + 8, statusX + 5, cursor + 13, statusColor);
            g.text(font, statusText, statusX + 9, cursor + 6, statusColor, true);
            String profile = "Profile: " + (model.profileLabel() == null || model.profileLabel().isBlank()
                    ? "None" : model.profileLabel());
            profile = trim(font, profile, Math.max(20, statusX - PAD - 8));
            g.text(font, profile, PAD, cursor + 5, palette.textMuted(), true);
        }
    }

    private static void drawDetailRow(GuiGraphicsExtractor g, Font font, String label, String value,
                                      int valueColor, int y, Palette palette) {
        g.text(font, label, PAD, y, palette.textMuted(), true);
        g.text(font, value, RIGHT - font.width(value), y, valueColor, true);
    }

    private static void drawSparkline(GuiGraphicsExtractor g, Font font, HudModel model, Palette palette,
                                      int x, int y, int width, int height, float opacity) {
        roundRect(g, x, y, width, height, withAlpha(palette.panelAlt(), 0.72D * opacity));
        int plotLeft = x + 4;
        int plotRight = x + width - 4;
        int plotTop = y + 4;
        int plotBottom = y + height - 5;

        // Horizontal guide lines.
        g.fill(plotLeft, y + height / 2, plotRight, y + height / 2 + 1, withAlpha(palette.border(), 0.30D * opacity));
        g.fill(plotLeft, plotBottom, plotRight, plotBottom + 1, withAlpha(palette.border(), 0.55D * opacity));

        List<Sample> samples = model.samples();
        if (samples == null || samples.size() < 2) {
            // Waiting for a second sample: show a calm baseline with a single dot.
            int midY = (plotTop + plotBottom) / 2;
            g.fill(plotLeft, midY, plotRight, midY + 1, withAlpha(palette.accent(), 0.35D));
            g.fill(plotLeft, midY - 1, plotLeft + 2, midY + 2, palette.accent());
            return;
        }

        long firstTime = samples.get(0).timeMs();
        long lastTime = samples.get(samples.size() - 1).timeMs();
        double timeSpan = Math.max(1.0D, lastTime - firstTime);
        long minAmount = Long.MAX_VALUE;
        long maxAmount = Long.MIN_VALUE;
        for (Sample sample : samples) {
            minAmount = Math.min(minAmount, sample.amount());
            maxAmount = Math.max(maxAmount, sample.amount());
        }
        double amountSpan = Math.max(1.0D, maxAmount - minAmount);
        boolean flat = maxAmount == minAmount;

        int points = Math.max(2, (plotRight - plotLeft) / 2);
        int cursorIndex = 0;
        int lastX = plotLeft;
        int lastY = flat ? (plotTop + plotBottom) / 2 : plotBottom;
        for (int i = 0; i < points; i++) {
            double fraction = i / (double) (points - 1);
            long targetTime = firstTime + (long) (timeSpan * fraction);
            while (cursorIndex < samples.size() - 1 && samples.get(cursorIndex + 1).timeMs() <= targetTime) {
                cursorIndex++;
            }
            Sample left = samples.get(cursorIndex);
            Sample right = cursorIndex < samples.size() - 1 ? samples.get(cursorIndex + 1) : left;
            double value;
            if (right.timeMs() > left.timeMs()) {
                double local = (targetTime - left.timeMs()) / (double) (right.timeMs() - left.timeMs());
                local = Math.max(0.0D, Math.min(1.0D, local));
                value = left.amount() + (right.amount() - left.amount()) * local;
            } else {
                value = left.amount();
            }
            int py = flat ? (plotTop + plotBottom) / 2
                    : plotBottom - (int) Math.round((value - minAmount) / amountSpan * (plotBottom - plotTop));
            py = Math.max(plotTop, Math.min(plotBottom - 1, py));
            int px = plotLeft + (int) Math.round(fraction * (plotRight - plotLeft - 2));
            // Faint area under the curve, then the 2px line segment.
            g.fill(px, py + 2, px + 2, plotBottom, withAlpha(palette.accent(), 0.12D * opacity + 0.03D));
            g.fill(px, py - 1, px + 2, py + 1, palette.accent());
            lastX = px;
            lastY = py;
        }
        // Bright leading marker at the most recent sample.
        g.fill(lastX, lastY - 2, lastX + 3, lastY + 1, palette.text());
    }

    private static int statusColor(Status status, Palette palette) {
        if (status == null) {
            return palette.textMuted();
        }
        return switch (status) {
            case CONNECTED -> palette.positive();
            case DEMO, AUTHENTICATING -> palette.warning();
            case ERROR -> palette.danger();
            case LOADING -> palette.accent();
            case WAITING -> palette.textMuted();
        };
    }

    private static String statusShort(Status status) {
        if (status == null) {
            return "Idle";
        }
        return switch (status) {
            case CONNECTED -> "Live";
            case DEMO -> "Demo";
            case AUTHENTICATING -> "Signing in";
            case LOADING -> "Syncing";
            case ERROR -> "Error";
            case WAITING -> "Waiting";
        };
    }

    // ------------------------------------------------------------------
    // Shared drawing helpers (also used by TrackerScreen)
    // ------------------------------------------------------------------

    public static void roundRect(GuiGraphicsExtractor g, int x, int y, int width, int height, int color) {
        if (width <= 0 || height <= 0) {
            return;
        }
        if (width < 5 || height < 5) {
            g.fill(x, y, x + width, y + height, color);
            return;
        }
        g.fill(x + 2, y, x + width - 2, y + height, color);
        g.fill(x, y + 2, x + 2, y + height - 2, color);
        g.fill(x + width - 2, y + 2, x + width, y + height - 2, color);
    }

    public static int withAlpha(int color, double alpha) {
        double clamped = Math.max(0.0D, Math.min(1.0D, alpha));
        int baseAlpha = (color >>> 24) & 0xFF;
        int a = (int) Math.round(baseAlpha * clamped);
        return (a << 24) | (color & 0xFFFFFF);
    }

    public static String trim(Font font, String text, int maxWidth) {
        if (text == null) {
            return "";
        }
        if (maxWidth <= 0) {
            return "";
        }
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String dots = "...";
        int dotsWidth = font.width(dots);
        if (dotsWidth >= maxWidth) {
            return font.plainSubstrByWidth(text, maxWidth);
        }
        return font.plainSubstrByWidth(text, maxWidth - dotsWidth) + dots;
    }
}
