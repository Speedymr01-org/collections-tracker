package dev.speedymr.collectionstracker.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.speedymr.collectionstracker.CollectionsTracker;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * Plain JSON-backed user settings. Gson serialises the public fields directly so the
 * file stays human editable and forward compatible (missing fields keep their defaults).
 */
public final class TrackerConfig {
    public static final List<String> THEMES = List.of("aurora", "ember", "violet", "mint");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    // Data source
    public String selectedCollection = "WHEAT";
    public String selectedProfileId = "";
    public boolean coopMode = true;
    public boolean demoMode = false;

    // HUD behaviour
    public boolean hudEnabled = true;
    public boolean persistentHud = true;
    public boolean onlySkyBlock = true;
    public boolean compactHud = true;

    // Appearance
    public String theme = "aurora";
    public float hudX = 0.012F;
    public float hudY = 0.12F;
    public float hudScale = 1.0F;
    public int hudOpacity = 90;

    // HUD widgets (secondary rows are opt-in so the default HUD stays compact)
    public boolean showRates = true;
    public boolean showEta = true;
    public boolean showXpRate = false;
    public boolean showNextReward = false;
    public boolean showSparkline = false;
    public boolean showProfile = false;

    // Live local tracking (inventory + sacks/chat) reconciled against the API
    public boolean liveTracking = true;

    // Polling / rate maths
    public int pollIntervalSeconds = 180;
    public int rateWindowSeconds = 120;

    public static TrackerConfig load(Path path) {
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                TrackerConfig loaded = GSON.fromJson(reader, TrackerConfig.class);
                if (loaded != null) {
                    loaded.sanitize();
                    return loaded;
                }
            } catch (Exception exception) {
                CollectionsTracker.LOGGER.warn("Could not read config at {}; using defaults: {}", path, exception.getMessage());
            }
        }
        TrackerConfig config = new TrackerConfig();
        config.sanitize();
        config.save(path);
        return config;
    }

    public void sanitize() {
        selectedCollection = selectedCollection == null || selectedCollection.isBlank() ? "WHEAT" : selectedCollection.trim();
        selectedProfileId = selectedProfileId == null ? "" : selectedProfileId.trim();
        if (theme == null || !THEMES.contains(theme)) {
            theme = "aurora";
        }
        if (Float.isNaN(hudX)) {
            hudX = 0.012F;
        }
        if (Float.isNaN(hudY)) {
            hudY = 0.12F;
        }
        if (Float.isNaN(hudScale)) {
            hudScale = 1.0F;
        }
        hudX = clamp(hudX, 0.0F, 1.0F);
        hudY = clamp(hudY, 0.0F, 1.0F);
        hudScale = clamp(hudScale, 0.5F, 1.6F);
        hudOpacity = Math.max(35, Math.min(100, hudOpacity));
        // Migrate the old 20s API polling default: live tracking now handles minute-to-minute
        // updates locally, so the API only needs to reconcile periodically.
        if (pollIntervalSeconds == 20) {
            pollIntervalSeconds = 180;
        }
        pollIntervalSeconds = Math.max(30, Math.min(600, pollIntervalSeconds));
        rateWindowSeconds = Math.max(30, Math.min(600, rateWindowSeconds));
    }

    public void save(Path path) {
        sanitize();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                GSON.toJson(this, writer);
            }
            try {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailure) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            CollectionsTracker.LOGGER.warn("Could not save config to {}: {}", path, exception.getMessage());
        }
    }

    public int themeIndex() {
        int index = THEMES.indexOf(theme);
        return index < 0 ? 0 : index;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
