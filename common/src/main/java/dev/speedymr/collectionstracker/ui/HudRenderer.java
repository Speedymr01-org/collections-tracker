package dev.speedymr.collectionstracker.ui;

import dev.speedymr.collectionstracker.CollectionTrackerClient;
import dev.speedymr.collectionstracker.CollectionTrackerClient.Status;
import dev.speedymr.collectionstracker.CollectionsTracker;
import dev.speedymr.collectionstracker.compat.McCompat;
import dev.speedymr.collectionstracker.config.TrackerConfig;
import dev.speedymr.collectionstracker.data.CollectionCatalog.CollectionDef;
import dev.speedymr.collectionstracker.data.CollectionCatalog.Tier;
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
import java.util.Locale;

/**
 * Draws the persistent HUD (and the interactive preview used by the configuration
 * screen). The default layout is deliberately compact and automatically drops
 * secondary rows on small GUI sizes so it never overwhelms the screen. All text is
 * drawn with the bundled UI font via {@link Text}.
 */
public final class HudRenderer {
    public static final int WIDTH = 212;
    private static final int PAD = 10;
    private static final int RIGHT = WIDTH - PAD;
    private static final int ROW = 12;
    private static final int TOP_ROW = 61;
    private static final int EMPTY_HEIGHT = 62;
    private static final int COMPACT_ROW_HEIGHT = 80;
    private static final int COMPACT_BARE_HEIGHT = 68;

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
            int guiWidth = graphics.guiWidth();
            int guiHeight = graphics.guiHeight();
            if (guiWidth <= 0 || guiHeight <= 0) {
                return;
            }
            // On small GUI sizes automatically fall back to the compact layout.
            boolean compact = config.compactHud || guiWidth < 440 || guiHeight < 250;
            HudModel model = buildModel(client, false);
            int baseHeight = heightFor(model, config, compact);
            float scale = effectiveScale(config.hudScale, baseHeight, guiWidth, guiHeight, 8.0F);
            // For scales below 1.0 we do NOT matrix-scale (which blurs the font atlas).
            // Instead we shrink the panel width and re-layout within it, keeping text at 1:1.
            // For scales above 1.0 we matrix-scale the whole panel (text gets larger, still crisp).
            int panelW = Math.round(WIDTH * Math.min(scale, 1.0F));
            float matrixScale = Math.max(scale, 1.0F);
            float panelWidth = panelW * matrixScale;
            float panelHeight = baseHeight * matrixScale;
            float x = config.hudX * Math.max(0.0F, guiWidth - panelWidth);
            float y = config.hudY * Math.max(0.0F, guiHeight - panelHeight);
            drawPanel(graphics, minecraft.font, client, config, model, x, y, matrixScale, panelW, 1.0F, compact);
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.warn("HUD render failed", exception);
        }
    }

    /** Base (unscaled) height of the HUD as it would be drawn in preview mode. */
    public static int previewHeight(Font font) {
        CollectionTrackerClient client = CollectionTrackerClient.get();
        TrackerConfig config = client.config();
        return heightFor(buildModel(client, true), config, config.compactHud);
    }

    /** Effective preview scale for the screen's preview pane. */
    public static float fitScale(float requestedScale, int baseHeight, float availableWidth, float availableHeight) {
        return effectiveScale(requestedScale, baseHeight, (int) availableWidth, (int) availableHeight, 8.0F);
    }

    /** Draws the HUD onto the configuration screen's preview pane. */
    public static void drawPreview(GuiGraphicsExtractor graphics, Font font, float x, float y, float scale, float alphaMultiplier) {
        CollectionTrackerClient client = CollectionTrackerClient.get();
        TrackerConfig config = client.config();
        HudModel model = buildModel(client, true);
        // Preview pane always uses full WIDTH (it's a thumbnail, blurring is acceptable there).
        drawPanel(graphics, font, client, config, model, x, y, scale, WIDTH, alphaMultiplier, config.compactHud);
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

        var engine = client.engine();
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
        double rate = Math.max(45.0D, remaining / 3.0D);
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

    private static int heightFor(HudModel model, TrackerConfig config, boolean compact) {
        if (model.empty()) {
            return EMPTY_HEIGHT;
        }
        if (compact) {
            return (config.showRates || config.showEta) ? COMPACT_ROW_HEIGHT : COMPACT_BARE_HEIGHT;
        }
        int cursor = TOP_ROW;
        if (config.showRates) {
            cursor += ROW;
        }
        if (config.showEta) {
            cursor += ROW;
        }
        if (config.showXpRate) {
            cursor += ROW;
        }
        boolean hasSecondary = config.showNextReward || config.showSparkline || config.showProfile;
        if (hasSecondary) {
            cursor += 3;
        }
        if (config.showNextReward) {
            cursor += ROW * 2;
        }
        if (config.showSparkline) {
            cursor += 27;
        }
        if (config.showProfile) {
            cursor += 17;
        }
        return cursor + 6;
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
                                  HudModel model, float x, float y, float matrixScale, int panelW, float alphaMultiplier, boolean compact) {
        int baseHeight = heightFor(model, config, compact);
        Palette palette = Themes.byKey(config.theme);
        float opacity = Math.max(0.0F, Math.min(1.0F, config.hudOpacity / 100.0F * alphaMultiplier));
        if (opacity <= 0.01F) {
            return;
        }

        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(matrixScale, matrixScale);

        g.fill(2, 3, panelW + 2, baseHeight + 3, withAlpha(0xFF000000, 0.35D * opacity));
        roundRect(g, 0, 0, panelW, baseHeight, withAlpha(palette.border(), 0.85D * opacity));
        roundRect(g, 1, 1, panelW - 2, baseHeight - 2, withAlpha(palette.panel(), 0.94D * opacity));
        g.fillGradient(3, 1, panelW - 3, 3,
                withAlpha(palette.accent(), 0.95D * opacity),
                withAlpha(palette.accentSecondary(), 0.95D * opacity));

        int right = panelW - PAD;
        if (model.empty()) {
            drawEmpty(g, font, model, palette, opacity, right);
        } else {
            drawRich(g, font, model, config, palette, opacity, compact, right);
        }
        pose.popMatrix();
    }

    private static void drawEmpty(GuiGraphicsExtractor g, Font font, HudModel model, Palette palette, float opacity, int right) {
        g.fill(PAD, 11, PAD + 4, 15, palette.accent());
        Text.draw(g, font, "COLLECTIONS TRACKER", PAD + 8, 8, withAlpha(palette.textMuted(), 0.95D), true);
        Text.drawRight(g, font, "SETUP", right, 8, withAlpha(palette.warning(), 0.95D), true);

        Text.draw(g, font, trim(font, model.emptyTitle(), right - PAD), PAD, 21, palette.text(), true);
        Text.draw(g, font, trim(font, model.emptyBody(), right - PAD), PAD, 33, palette.textMuted(), true);
        Text.draw(g, font, trim(font, model.emptyHint(), right - PAD), PAD, 45, palette.accent(), true);
    }

    private static void drawRich(GuiGraphicsExtractor g, Font font, HudModel model, TrackerConfig config,
                                 Palette palette, float opacity, boolean compact, int right) {
        CollectionDef def = model.def();
        Tier next = def.nextTier(model.amount());
        boolean maxed = next == null;

        // Header: label on the left, category on the right.
        g.fill(PAD, 11, PAD + 4, 15, palette.accent());
        Text.draw(g, font, "COLLECTIONS TRACKER", PAD + 8, 8, withAlpha(palette.textMuted(), 0.95D), true);
        String category = def.categoryName().toUpperCase(Locale.ROOT);
        Text.drawRight(g, font, category, right, 8, withAlpha(palette.textMuted(), 0.85D), true);

        // Collection title + tier badge.
        String tierLabel = maxed ? "MAXED" : Format.tier(def.tierReached(model.amount())).toUpperCase(Locale.ROOT);
        int badgeWidth = Text.width(font, tierLabel) + 8;
        int badgeColor = maxed ? palette.positive() : palette.accent();
        roundRect(g, right - badgeWidth, 19, badgeWidth, 12, withAlpha(badgeColor, 0.20D));
        Text.draw(g, font, tierLabel, right - badgeWidth + 4, 21, badgeColor, true);
        String title = trim(font, def.name(), right - PAD - badgeWidth - 6);
        Text.draw(g, font, title, PAD, 21, palette.text(), true);

        // Amount line: current / target and percentage.
        String amountText = Format.number(model.amount());
        String targetText = maxed ? "MAXED" : "/ " + Format.compact(next.amountRequired());
        Text.draw(g, font, amountText, PAD, 35, palette.text(), true);
        Text.draw(g, font, targetText, PAD + Text.width(font, amountText) + 4, 35, palette.textMuted(), true);
        String percent = Format.percent((float) model.progress());
        Text.drawRight(g, font, percent, right, 35, badgeColor, true);

        // Progress bar.
        int barY = 49;
        int barHeight = 5;
        int barW = right - PAD;
        roundRect(g, PAD, barY, barW, barHeight, withAlpha(palette.barTrack(), 0.95D));
        float progress = Math.max(0.0F, Math.min(1.0F, (float) model.progress()));
        int filled = Math.round(barW * progress);
        if (filled > 0) {
            filled = Math.max(4, Math.min(barW, filled));
            roundRect(g, PAD, barY, filled, barHeight, palette.accent());
            g.fillGradient(PAD + 1, barY + 1, PAD + Math.max(2, filled - 1), barY + barHeight - 1,
                    withAlpha(palette.accent(), 0.95D), withAlpha(palette.accentSecondary(), 0.95D));
        }

        int cursor = TOP_ROW;
        if (compact) {
            boolean rates = config.showRates;
            boolean eta = config.showEta;
            if (rates && eta) {
                String etaText = maxed ? "Complete" : (model.eta() < 0.0D ? "--" : Format.eta(model.eta()));
                String left = Format.rate(model.rate());
                String rightStr = "ETA " + etaText;
                Text.draw(g, font, left, PAD, cursor, palette.accent(), true);
                Text.drawRight(g, font, rightStr, right, cursor, palette.text(), true);
            } else if (rates) {
                Text.draw(g, font, "Rate " + Format.rate(model.rate()), PAD, cursor, palette.accent(), true);
            } else if (eta) {
                String etaText = maxed ? "Complete" : (model.eta() < 0.0D ? "--" : Format.eta(model.eta()));
                Text.draw(g, font, "ETA " + etaText, PAD, cursor, palette.text(), true);
            }
            return;
        }

        if (config.showRates) {
            drawDetailRow(g, font, "Rate", Format.rate(model.rate()), palette.accent(), cursor, right, palette);
            cursor += ROW;
        }
        if (config.showEta) {
            String eta = maxed ? "Complete" : (model.eta() < 0.0D ? "--" : Format.eta(model.eta()));
            drawDetailRow(g, font, "ETA to next tier", eta, palette.text(), cursor, right, palette);
            cursor += ROW;
        }
        if (config.showXpRate) {
            String xp = "+" + Format.rate(model.xpRate());
            drawDetailRow(g, font, "SkyBlock XP / min", xp, palette.positive(), cursor, right, palette);
            cursor += ROW;
        }
        if (config.showNextReward || config.showSparkline || config.showProfile) {
            cursor += 3;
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
            Text.draw(g, font, heading, PAD, cursor, headingColor, true);
            cursor += ROW;
            Text.draw(g, font, trim(font, line, right - PAD), PAD, cursor, palette.text(), true);
            cursor += ROW;
        }
        if (config.showSparkline) {
            drawSparkline(g, font, model, palette, PAD, cursor, right - PAD, 22, opacity);
            cursor += 27;
        }
        if (config.showProfile) {
            g.fill(PAD, cursor - 2, right, cursor - 1, withAlpha(palette.border(), 0.80D * opacity));
            String statusText = model.statusShort();
            int statusColor = statusColor(model.status(), palette);
            int statusWidth = Text.width(font, statusText) + 8;
            int statusX = right - statusWidth;
            g.fill(statusX, cursor + 3, statusX + 4, cursor + 7, statusColor);
            Text.draw(g, font, statusText, statusX + 7, cursor + 1, statusColor, true);
            String profile = "Profile: " + (model.profileLabel() == null || model.profileLabel().isBlank()
                    ? "None" : model.profileLabel());
            profile = trim(font, profile, Math.max(20, statusX - PAD - 6));
            Text.draw(g, font, profile, PAD, cursor + 1, palette.textMuted(), true);
        }
    }

    private static void drawDetailRow(GuiGraphicsExtractor g, Font font, String label, String value,
                                      int valueColor, int y, int right, Palette palette) {
        Text.draw(g, font, label, PAD, y, palette.textMuted(), true);
        Text.drawRight(g, font, value, right, y, valueColor, true);
    }

    private static void drawSparkline(GuiGraphicsExtractor g, Font font, HudModel model, Palette palette,
                                      int x, int y, int width, int height, float opacity) {
        roundRect(g, x, y, width, height, withAlpha(palette.panelAlt(), 0.72D * opacity));
        int plotLeft = x + 4;
        int plotRight = x + width - 4;
        int plotTop = y + 3;
        int plotBottom = y + height - 4;

        g.fill(plotLeft, y + height / 2, plotRight, y + height / 2 + 1, withAlpha(palette.border(), 0.30D * opacity));
        g.fill(plotLeft, plotBottom, plotRight, plotBottom + 1, withAlpha(palette.border(), 0.55D * opacity));

        List<Sample> samples = model.samples();
        if (samples == null || samples.size() < 2) {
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
            g.fill(px, py + 2, px + 2, plotBottom, withAlpha(palette.accent(), 0.12D * opacity + 0.03D));
            g.fill(px, py - 1, px + 2, py + 1, palette.accent());
            lastX = px;
            lastY = py;
        }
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
        return Text.trim(font, text, maxWidth);
    }
}
