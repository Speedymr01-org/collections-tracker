package dev.speedymr.collectionstracker;

import com.mojang.blaze3d.platform.InputConstants;
import dev.speedymr.collectionstracker.compat.McCompat;
import dev.speedymr.collectionstracker.config.TrackerConfig;
import dev.speedymr.collectionstracker.data.ApiAuthentication;
import dev.speedymr.collectionstracker.data.CollectionCatalog;
import dev.speedymr.collectionstracker.data.CollectionCatalog.CollectionDef;
import dev.speedymr.collectionstracker.data.SkyBlockApiClient;
import dev.speedymr.collectionstracker.data.SkyBlockProfiles;
import dev.speedymr.collectionstracker.logic.TrackerEngine;
import dev.speedymr.collectionstracker.tracking.LocalCollectionTracker;
import dev.speedymr.collectionstracker.ui.TrackerScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Shared client controller. All mutable state is touched on the Minecraft client thread;
 * HTTP callbacks only enqueue work via {@link #pending}.
 */
public final class CollectionTrackerClient {
    public enum Status {
        AUTHENTICATING,
        WAITING,
        LOADING,
        CONNECTED,
        ERROR,
        DEMO
    }

    private static final String BUNDLED_CATALOG = "/assets/collectionstracker/collections.json";
    private static final long CATALOG_REFRESH_MS = 6L * 60L * 60L * 1000L;
    private static final long CATALOG_RETRY_MS = 10L * 60L * 1000L;

    public static final KeyMapping OPEN_KEY = new KeyMapping(
            "key.collectionstracker.open",
            McCompat.keyboardType(),
            InputConstants.KEY_BACKSPACE,
            KeyMapping.Category.MISC
    );

    private static final CollectionTrackerClient INSTANCE = new CollectionTrackerClient();

    private final TrackerEngine engine = new TrackerEngine();
    private final LocalCollectionTracker localTracker = new LocalCollectionTracker();
    private final ConcurrentLinkedQueue<Runnable> pending = new ConcurrentLinkedQueue<>();
    private final Map<String, Long> demoAmounts = new LinkedHashMap<>();

    private TrackerConfig config = new TrackerConfig();
    private Path configPath;
    private CollectionCatalog bundledCatalog = CollectionCatalog.EMPTY;
    private CollectionCatalog catalog = CollectionCatalog.EMPTY;
    private boolean started;
    private boolean initialized;

    private SkyBlockProfiles profiles = SkyBlockProfiles.empty();
    private SkyBlockProfiles.Profile activeProfile;
    private Map<String, Long> activeCollections = Map.of();
    private String playerUuidNoDashes = "";

    private Status status = Status.WAITING;
    private String apiStatus = "Waiting for a world...";
    private String lastError;
    private long lastProfileSuccessAt;
    private boolean profileLoading;
    private int profileRequestSeq;
    private long nextProfilePollAt;
    private boolean forcePoll;

    private boolean onSkyBlock;
    private boolean catalogLoading;
    private String catalogSource = "Bundled snapshot";
    private String catalogError = "";
    private long lastCatalogSuccessAt;
    private long nextCatalogPollAt;

    private long demoLastTickAt;

    // GUI collection sync state
    private Screen lastGuiScreen;
    private String lastGuiSignature = "";
    private long lastGuiScanAt = 0L;

    private CollectionTrackerClient() {
    }

    public static CollectionTrackerClient get() {
        return INSTANCE;
    }

    /** Called once from each loader entry point. Performs no Minecraft state access. */
    public void start() {
        if (started) {
            return;
        }
        started = true;
        bundledCatalog = CollectionCatalog.fromResource(BUNDLED_CATALOG);
        if (catalog.isEmpty()) {
            catalog = bundledCatalog;
        }
        if (bundledCatalog.isEmpty()) {
            CollectionsTracker.LOGGER.warn("Bundled collection snapshot is missing or unreadable");
        }
        localTracker.updateCatalog(catalog);
        nextCatalogPollAt = 0L;
        nextProfilePollAt = 0L;
    }

    public TrackerConfig config() {
        return config;
    }

    public CollectionCatalog catalog() {
        return catalog;
    }

    public TrackerEngine engine() {
        return engine;
    }

    public SkyBlockProfiles profiles() {
        return profiles;
    }

    public SkyBlockProfiles.Profile activeProfile() {
        return activeProfile;
    }

    public Map<String, Long> collectionAmounts() {
        return activeCollections;
    }

    public Status status() {
        return status;
    }

    public String apiStatus() {
        return apiStatus == null ? "" : apiStatus;
    }

    public String lastError() {
        return lastError;
    }

    public long lastProfileSuccessAt() {
        return lastProfileSuccessAt;
    }

    public boolean isProfileLoading() {
        return profileLoading;
    }

    public long nextProfilePollAt() {
        return nextProfilePollAt;
    }

    public boolean onSkyBlock() {
        return onSkyBlock;
    }

    public boolean isCatalogLoading() {
        return catalogLoading;
    }

    public String catalogSource() {
        return catalogSource;
    }

    public String catalogError() {
        return catalogError == null ? "" : catalogError;
    }

    public long lastCatalogSuccessAt() {
        return lastCatalogSuccessAt;
    }

    public boolean hasTrackedData() {
        return config.demoMode || activeProfile != null;
    }

    public boolean isDemo() {
        return config.demoMode;
    }

    public String profileLabel() {
        if (config.demoMode) {
            return "Demo Profile";
        }
        if (activeProfile == null) {
            return profiles.isEmpty() ? "No profile" : "Selecting...";
        }
        return activeProfile.displayName();
    }

    public CollectionDef trackedCollection() {
        CollectionDef def = catalog.find(config.selectedCollection);
        if (def == null) {
            def = catalog.find(catalog.defaultCollectionId());
        }
        return def;
    }

    public String selectedCollectionId() {
        CollectionDef def = trackedCollection();
        return def == null ? config.selectedCollection : def.id();
    }

    public long amountFor(String collectionId) {
        if (collectionId == null) {
            return 0L;
        }
        Long amount = activeCollections.get(collectionId);
        long base = amount == null ? 0L : amount;
        if (config.demoMode || !config.liveTracking) {
            return base;
        }
        return Math.max(0L, base + localTracker.delta(collectionId));
    }

    /** Locally tracked (not yet reconciled) gain for a collection since the last API sync. */
    public long localDeltaFor(String collectionId) {
        return config.demoMode || !config.liveTracking ? 0L : localTracker.delta(collectionId);
    }

    /** Receives system chat and action-bar messages from the loader event hooks. */
    public void onGameMessage(Component message, boolean overlay) {
        if (message == null) {
            return;
        }
        pending.offer(() -> {
            if (!config.demoMode && config.liveTracking) {
                localTracker.onMessage(message, overlay, System.currentTimeMillis());
            }
        });
    }

    /**
     * Called by loader screen-open hooks when any container screen initialises.
     * Scans all menu slots for Hypixel collection items and syncs their exact totals
     * directly — no waiting for the API poll.
     *
     * <p>Hypixel's category screens (e.g. "Farming Collections") show each collection's
     * progress line followed by its current total (e.g. "6,016/10k"); the numerator is
     * synced as soon as the server populates the screen's slots.</p>
     */
    public void onScreenOpen(Screen screen) {
        // The tick-driven scanner detects the new screen and scans it as soon as the
        // server populates its slots. Resetting here makes the first tick after opening
        // re-evaluate the screen immediately.
        if (screen != lastGuiScreen) {
            lastGuiScreen = screen;
            lastGuiSignature = "";
            lastGuiScanAt = 0L;
        }
    }

    // "Wheat X" -> "Wheat"; "Cocoa Beans" stays unchanged.
    private static final java.util.regex.Pattern TIER_SUFFIX_PATTERN = java.util.regex.Pattern.compile(
            "^(.+?)\\s+[IVXLCDM]+$");
    // Line under "Progress to <name> <tier>: <percent>%" is the progress bar, e.g. "6,016/10k".
    private static final java.util.regex.Pattern PROGRESS_VALUE_PATTERN = java.util.regex.Pattern.compile(
            "^([\\d,]+(?:\\.\\d+)?\\s*[kKmMbB]?)\\s*/\\s*.+$");
    // Detail screen top item: "Total Collected: 65,408".
    private static final java.util.regex.Pattern TOTAL_COLLECTED_PATTERN = java.util.regex.Pattern.compile(
            "(?i)^Total Collected:\\s*(.+)$");
    // Fallback for collection screens that print an explicit total, e.g. "Your Collection: 1,234,567".
    private static final java.util.regex.Pattern GUI_AMOUNT_PATTERN = java.util.regex.Pattern.compile(
            "(?i)^(?:your\\s+)?collection(?:\\s+amount)?\\s*:\\s*([\\d,]+(?:\\.\\d+)?\\s*[kKmMbB]?)$");

    private static String stripTierSuffix(String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        java.util.regex.Matcher matcher = TIER_SUFFIX_PATTERN.matcher(name);
        return matcher.matches() ? matcher.group(1).trim() : name;
    }

    /**
     * Reads the exact total for one collection item from the Collections category screen.
     * The tooltip contains a "Progress to &lt;name&gt; &lt;tier&gt;: &lt;percent&gt;%" line followed by
     * a progress line like "6,016/10k"; the numerator is the current total collected.
     *
     * @return true when a value was synced
     */
    private boolean syncCollectionSlot(ItemStack stack) {
        String itemName = ChatFormatting.stripFormatting(stack.getHoverName().getString()).trim();
        if (itemName.isEmpty()) {
            return false;
        }
        // Category/UI items (e.g. "Farming Collections", "Go Back") don't match a catalog name.
        String collectionId = catalog.findByName(itemName);
        if (collectionId == null) {
            collectionId = catalog.findByName(stripTierSuffix(itemName));
        }
        if (collectionId == null) {
            return false;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) {
            return false;
        }
        List<Component> lines = lore.lines();
        Long amount = null;
        for (int i = 0; i < lines.size() && amount == null; i++) {
            String plain = ChatFormatting.stripFormatting(lines.get(i).getString()).trim();
            if (plain.startsWith("Progress to ")) {
                // The progress bar line is immediately after the "Progress to ..." line.
                for (int j = i + 1; j < Math.min(i + 3, lines.size()); j++) {
                    String valueLine = ChatFormatting.stripFormatting(lines.get(j).getString()).trim();
                    if (valueLine.isEmpty()) {
                        continue;
                    }
                    java.util.regex.Matcher matcher = PROGRESS_VALUE_PATTERN.matcher(valueLine);
                    if (matcher.matches()) {
                        amount = LocalCollectionTracker.parseAmount(matcher.group(1));
                    }
                    break;
                }
                continue;
            }
            java.util.regex.Matcher totalMatcher = TOTAL_COLLECTED_PATTERN.matcher(plain);
            if (totalMatcher.matches()) {
                amount = LocalCollectionTracker.parseAmount(totalMatcher.group(1));
                continue;
            }
            java.util.regex.Matcher matcher = GUI_AMOUNT_PATTERN.matcher(plain);
            if (matcher.matches()) {
                amount = LocalCollectionTracker.parseAmount(matcher.group(1));
            }
        }
        if (amount == null || amount < 0L) {
            // Maxed collections only show rounded co-op contributions; leave them to the API.
            return false;
        }
        long apiBase = activeCollections.getOrDefault(collectionId, 0L);
        localTracker.syncFromGui(collectionId, amount, apiBase);
        CollectionsTracker.LOGGER.debug("[CollectionsTracker][GuiSync] item='{}' id={} total={} apiBase={}",
                itemName, collectionId, amount, apiBase);
        return true;
    }

    /** Scans collection container screens and syncs whenever their visible contents change. */
    private void scanOpenGui(Minecraft minecraft) {
        Screen screen = McCompat.screen(minecraft);
        if (screen != lastGuiScreen) {
            lastGuiScreen = screen;
            lastGuiSignature = "";
            lastGuiScanAt = 0L;
        }
        if (config.demoMode || !config.liveTracking) {
            return;
        }
        if (!(screen instanceof AbstractContainerScreen<?> cs)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastGuiScanAt < 200L) {
            return;
        }
        lastGuiScanAt = now;
        String title = ChatFormatting.stripFormatting(cs.getTitle() == null ? "" : cs.getTitle().getString()).trim();
        String titleLower = title.toLowerCase(Locale.ROOT);
        if (!titleLower.contains("collection")) {
            lastGuiSignature = "";
            return;
        }
        try {
            String signature = guiSignature(cs);
            if (signature.equals(lastGuiSignature)) {
                return;
            }
            lastGuiSignature = signature;
            // Temporary diagnostic dump for singular detail screens (e.g. "Wheat Collection");
            // category screens ("Farming Collections") use the compact sync logging below.
            if (!titleLower.endsWith("collections")) {
                dumpDetailScreen(cs, title);
            }
            List<Slot> slots = cs.getMenu().slots;
            int limit = Math.min(slots.size(), 54);
            int synced = 0;
            for (int i = 0; i < limit; i++) {
                ItemStack stack = slots.get(i).getItem();
                if (!stack.isEmpty() && syncCollectionSlot(stack)) {
                    synced++;
                }
            }
            if (synced > 0) {
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiSync] title='{}' synced {} collection(s)",
                        title, synced);
            }
        } catch (Exception ex) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker][GuiSync] Failed to scan GUI: {}", ex.toString());
        }
    }

    private static String guiSignature(AbstractContainerScreen<?> cs) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(cs.getClass().getName()).append('|').append(cs.getTitle().getString());
        List<Slot> slots = cs.getMenu().slots;
        int limit = Math.min(slots.size(), 54);
        for (int i = 0; i < limit; i++) {
            ItemStack stack = slots.get(i).getItem();
            if (stack.isEmpty()) {
                sb.append("|e");
                continue;
            }
            sb.append('|').append(stack.getItem()).append('x').append(stack.getCount())
                    .append('~').append(stack.getHoverName().getString());
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null) {
                for (Component line : lore.lines()) {
                    sb.append('~').append(line.getString());
                }
            }
        }
        return sb.toString();
    }

    /** Temporary full dump for collection detail screens so their lore format can be inspected. */
    private void dumpDetailScreen(AbstractContainerScreen<?> cs, String title) {
        List<Slot> slots = cs.getMenu().slots;
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] === BEGIN DETAIL GUI DUMP ===");
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] screenClass={} title='{}' slotCount={}",
                cs.getClass().getName(), title, slots.size());
        int limit = Math.min(slots.size(), 54);
        for (int i = 0; i < limit; i++) {
            ItemStack stack = slots.get(i).getItem();
            if (stack.isEmpty()) {
                continue;
            }
            String hoverRaw = stack.getHoverName().getString();
            String hover = ChatFormatting.stripFormatting(hoverRaw).trim();
            CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] item={} count={} hoverRaw='{}' hover='{}'",
                    i, safeString(stack.getItem()), stack.getCount(), hoverRaw, hover);
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore == null || lore.lines().isEmpty()) {
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] lore=<none>", i);
            } else {
                List<Component> lines = lore.lines();
                for (int j = 0; j < lines.size(); j++) {
                    CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}].lore[{}] raw='{}' plain='{}'",
                            i, j, lines.get(j).getString(), ChatFormatting.stripFormatting(lines.get(j).getString()).trim());
                }
            }
            CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] components={}", i, safeString(stack.getComponents()));
        }
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] === END DETAIL GUI DUMP ===");
    }

    private static String safeString(Object value) {
        try {
            return String.valueOf(value);
        } catch (Exception exception) {
            return "<error: " + exception + ">";
        }
    }

    public void resetLocalTracking() {
        localTracker.resetAll();
    }

    /** Opens the interactive overlay when the Backspace key mapping is pressed. */
    public void tick(Minecraft minecraft) {
        ensureInitialized(minecraft);
        processPending();
        scanOpenGui(minecraft);
        long now = System.currentTimeMillis();

        if (McCompat.screen(minecraft) == null && OPEN_KEY.consumeClick()) {
            McCompat.setScreen(minecraft, new TrackerScreen());
        }

        updatePlayerContext(minecraft);
        if (!config.demoMode && !config.liveTracking) {
            localTracker.resetSnapshot();
        }
        if (catalog.isEmpty() && !catalogLoading) {
            refreshCatalog(minecraft, false);
        } else if (!catalogLoading && (nextCatalogPollAt == 0L || now >= nextCatalogPollAt)) {
            refreshCatalog(minecraft, false);
        }

        if (config.demoMode) {
            tickDemo(now);
            syncEngine(now);
            updateApiStatus(minecraft, now);
            return;
        }

        if (ApiAuthentication.getToken() == null) {
            if (!profiles.isEmpty() || activeProfile != null) {
                clearProfileState();
            }
            syncEngine(now);
            updateApiStatus(minecraft, now);
            return;
        }

        boolean eligible = forcePoll || (minecraft.player != null && (onSkyBlock || !config.onlySkyBlock));
        if (eligible && !profileLoading && (forcePoll || now >= nextProfilePollAt)) {
            forcePoll = false;
            startProfilePoll(minecraft, now);
        }

        syncEngine(now);
        updateApiStatus(minecraft, now);
    }

    private void ensureInitialized(Minecraft minecraft) {
        if (initialized) {
            return;
        }
        initialized = true;
        if (!started) {
            start();
        }
        if (minecraft.gameDirectory != null) {
            configPath = minecraft.gameDirectory.toPath().resolve("config").resolve("collectionstracker.json");
            config = TrackerConfig.load(configPath);
            ApiAuthentication.init();
        }
        if (catalog.isEmpty()) {
            catalog = bundledCatalog;
        }
        ensureSelectionValid(false);
        if (config.demoMode) {
            ensureDemoAmounts();
            refreshDerived();
            status = Status.DEMO;
        }
        nextProfilePollAt = 0L;
        nextCatalogPollAt = 0L;
    }

    private void processPending() {
        Runnable task;
        while ((task = pending.poll()) != null) {
            try {
                task.run();
            } catch (Exception exception) {
                CollectionsTracker.LOGGER.warn("Failed to apply background result", exception);
            }
        }
    }

    private void updatePlayerContext(Minecraft minecraft) {
        UUID uuid = null;
        if (minecraft.getUser() != null && minecraft.getUser().getProfileId() != null) {
            uuid = minecraft.getUser().getProfileId();
        } else if (minecraft.player != null) {
            uuid = minecraft.player.getUUID();
        }
        String normalized = uuid == null ? "" : uuid.toString().replace("-", "").toLowerCase(Locale.ROOT);
        if (!normalized.equals(playerUuidNoDashes)) {
            playerUuidNoDashes = normalized;
            profileRequestSeq++;
            profileLoading = false;
            clearProfileState();
            nextProfilePollAt = 0L;
            forcePoll = false;
        }
        onSkyBlock = detectSkyBlock(minecraft);
    }

    /** Detects the Hypixel SkyBlock sidebar. Exposed for HUD visibility checks. */
    public static boolean detectSkyBlock(Minecraft minecraft) {
        if (minecraft == null || minecraft.level == null) {
            return false;
        }
        try {
            Objective objective = minecraft.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
            if (objective != null) {
                String title = objective.getDisplayName().getString().toUpperCase(Locale.ROOT);
                String compact = title.replace(" ", "");
                if (compact.contains("SKYBLOCK")) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            // Fall through to the server address heuristic.
        }
        ServerData server = minecraft.getCurrentServer();
        if (server != null && server.ip != null) {
            String ip = server.ip.toLowerCase(Locale.ROOT);
            return ip.contains("hypixel.net") || ip.contains("hypixel");
        }
        return false;
    }

    private void clearProfileState() {
        profiles = SkyBlockProfiles.empty();
        activeProfile = null;
        activeCollections = Map.of();
        engine.clear();
        localTracker.resetAll();
    }

    // ------------------------------------------------------------------
    // Catalogue handling
    // ------------------------------------------------------------------

    public void refreshCatalogNow() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null) {
            refreshCatalog(minecraft, true);
        }
    }

    private void refreshCatalog(Minecraft minecraft, boolean manual) {
        if (catalogLoading) {
            return;
        }
        catalogLoading = true;
        if (manual) {
            catalogError = "";
        }
        SkyBlockApiClient.fetchCatalog().whenComplete((result, throwable) -> pending.offer(() -> {
            catalogLoading = false;
            long now = System.currentTimeMillis();
            if (throwable != null) {
                catalogError = "Request failed: " + throwable.getMessage();
                catalogSource = bundledCatalog.isEmpty() ? "Unavailable" : "Bundled snapshot";
                nextCatalogPollAt = now + CATALOG_RETRY_MS;
                return;
            }
            if (result != null && result.ok()) {
                CollectionCatalog live = result.value();
                catalog = live;
                localTracker.updateCatalog(catalog);
                catalogSource = "Live Hypixel catalog";
                catalogError = "";
                lastCatalogSuccessAt = now;
                nextCatalogPollAt = now + CATALOG_REFRESH_MS;
                ensureSelectionValid(true);
                if (config.demoMode) {
                    ensureDemoAmounts();
                }
                syncEngine(now);
            } else {
                catalogError = result == null ? "No response from Hypixel." : result.error();
                if (catalog.isEmpty()) {
                    catalog = bundledCatalog;
                }
                catalogSource = bundledCatalog.isEmpty() ? "Unavailable" : "Bundled snapshot";
                nextCatalogPollAt = now + CATALOG_RETRY_MS;
                CollectionsTracker.LOGGER.warn("Using bundled collection snapshot: {}", catalogError);
            }
        }));
    }

    private void ensureSelectionValid(boolean saveIfChanged) {
        if (catalog.isEmpty()) {
            return;
        }
        if (catalog.find(config.selectedCollection) == null) {
            config.selectedCollection = catalog.defaultCollectionId();
            if (saveIfChanged) {
                saveConfig();
            }
        }
    }

    // ------------------------------------------------------------------
    // Profile polling and derived state
    // ------------------------------------------------------------------

    public void requestProfilesNow() {
        forcePoll = true;
        nextProfilePollAt = 0L;
        lastError = null;
    }

    public void setDemoMode(boolean enabled) {
        if (config.demoMode == enabled) {
            return;
        }
        config.demoMode = enabled;
        profileRequestSeq++;
        profileLoading = false;
        lastError = null;
        localTracker.resetAll();
        if (enabled) {
            forcePoll = false;
            demoLastTickAt = 0L;
            ensureDemoAmounts();
            refreshDerived();
            status = Status.DEMO;
        } else {
            demoLastTickAt = 0L;
            demoAmounts.clear();
            refreshDerived();
            nextProfilePollAt = 0L;
            ApiAuthentication.init();
            forcePoll = ApiAuthentication.getToken() != null;
        }
        saveConfig();
        syncEngine(System.currentTimeMillis());
        updateApiStatus(Minecraft.getInstance(), System.currentTimeMillis());
    }

    public void selectCollection(String collectionId) {
        if (catalog.find(collectionId) == null) {
            return;
        }
        config.selectedCollection = collectionId;
        saveConfig();
        syncEngine(System.currentTimeMillis());
    }

    /** Cycles the profile override; {@code direction} is +1 or -1. */
    public void cycleProfile(int direction) {
        List<SkyBlockProfiles.Profile> list = profiles.profiles();
        if (list.isEmpty()) {
            return;
        }
        int count = list.size() + 1; // index 0 = Auto
        int current = 0;
        if (config.selectedProfileId != null && !config.selectedProfileId.isBlank()) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).profileId().equals(config.selectedProfileId)) {
                    current = i + 1;
                    break;
                }
            }
        }
        int next = Math.floorMod(current + (direction >= 0 ? 1 : -1), count);
        config.selectedProfileId = next == 0 ? "" : list.get(next - 1).profileId();
        saveConfig();
        refreshDerived();
        syncEngine(System.currentTimeMillis());
        updateApiStatus(Minecraft.getInstance(), System.currentTimeMillis());
    }

    /** Selects the auto profile (index 0) or a concrete profile by index (1..n). */
    public void selectProfileIndex(int index) {
        List<SkyBlockProfiles.Profile> list = profiles.profiles();
        if (index <= 0 || index > list.size()) {
            config.selectedProfileId = "";
        } else {
            config.selectedProfileId = list.get(index - 1).profileId();
        }
        saveConfig();
        refreshDerived();
        syncEngine(System.currentTimeMillis());
    }

    /** Called by the UI after mutating settings directly. */
    public void configChanged() {
        config.sanitize();
        ensureSelectionValid(false);
        if (!config.liveTracking || config.demoMode) {
            localTracker.resetAll();
        }
        saveConfig();
        if (config.demoMode) {
            ensureDemoAmounts();
        }
        refreshDerived();
        long now = System.currentTimeMillis();
        syncEngine(now);
        updateApiStatus(Minecraft.getInstance(), now);
    }

    private void startProfilePoll(Minecraft minecraft, long now) {
        UUID uuid = null;
        if (minecraft.getUser() != null && minecraft.getUser().getProfileId() != null) {
            uuid = minecraft.getUser().getProfileId();
        } else if (minecraft.player != null) {
            uuid = minecraft.player.getUUID();
        }
        if (uuid == null) {
            lastError = "Player UUID is not available yet. Join a world and try again.";
            return;
        }
        int requestId = ++profileRequestSeq;
        profileLoading = true;
        lastError = null;
        SkyBlockApiClient.fetchProfiles(uuid).whenComplete((result, throwable) -> pending.offer(() -> {
            if (requestId != profileRequestSeq) {
                return;
            }
            profileLoading = false;
            long done = System.currentTimeMillis();
            if (throwable != null) {
                applyProfileFailure("Request failed: " + throwable.getMessage(), done);
                return;
            }
            if (result == null) {
                applyProfileFailure("No response from Hypixel.", done);
                return;
            }
            if (!result.ok()) {
                applyProfileFailure(result.error(), done);
                return;
            }
            if (config.demoMode || ApiAuthentication.getToken() == null) {
                return;
            }
            SkyBlockProfiles fetched = result.value();
            if (fetched.isEmpty()) {
                applyProfileFailure("No SkyBlock profiles found for this account.", done);
                return;
            }
            String previousProfileId = activeProfile == null ? "" : activeProfile.profileId();
            Map<String, Long> previousApi = activeCollections;
            profiles = fetched;
            lastError = null;
            lastProfileSuccessAt = done;
            nextProfilePollAt = done + config.pollIntervalSeconds * 1000L;
            refreshDerived();
            String freshProfileId = activeProfile == null ? "" : activeProfile.profileId();
            boolean sameProfile = !previousProfileId.isEmpty() && previousProfileId.equals(freshProfileId);
            localTracker.reconcile(previousApi, activeCollections, sameProfile, config.demoMode);
            syncEngine(done);
            updateApiStatus(minecraft, done);
        }));
    }

    private void applyProfileFailure(String error, long done) {
        lastError = error;
        long retryMs = Math.max(8_000L, (config.pollIntervalSeconds * 1000L) / 2L);
        nextProfilePollAt = done + retryMs;
        updateApiStatus(Minecraft.getInstance(), done);
    }

    private void updateApiStatus(Minecraft minecraft, long now) {
        if (config.demoMode) {
            status = Status.DEMO;
            apiStatus = "Demo mode - simulated data";
            return;
        }
        if (ApiAuthentication.getToken() == null) {
            status = Status.AUTHENTICATING;
            apiStatus = "Authenticating via Mojang...";
            return;
        }
        if (profileLoading) {
            status = Status.LOADING;
            apiStatus = "Fetching SkyBlock profiles...";
            return;
        }
        if (lastError != null && !lastError.isBlank()) {
            status = Status.ERROR;
            apiStatus = lastError;
            return;
        }
        if (lastProfileSuccessAt > 0L && !profiles.isEmpty()) {
            status = Status.CONNECTED;
            apiStatus = "Synced " + dev.speedymr.collectionstracker.util.Format.ago(lastProfileSuccessAt, now);
            return;
        }
        status = Status.WAITING;
        if (minecraft == null || minecraft.player == null) {
            apiStatus = "Join a world to sync your profile.";
        } else if (config.onlySkyBlock && !onSkyBlock) {
            apiStatus = "Waiting for SkyBlock...";
        } else {
            apiStatus = "Ready to fetch your profile.";
        }
    }

    private void refreshDerived() {
        if (config.demoMode) {
            activeProfile = null;
            activeCollections = Collections.unmodifiableMap(demoAmounts);
            return;
        }
        activeProfile = profiles.resolve(config.selectedProfileId);
        activeCollections = SkyBlockProfiles.collectionFor(activeProfile, playerUuidNoDashes, config.coopMode);
    }

    // ------------------------------------------------------------------
    // Demo simulator
    // ------------------------------------------------------------------

    private void ensureDemoAmounts() {
        for (CollectionDef def : catalog.collections()) {
            demoAmounts.computeIfAbsent(def.id(), key -> demoBaseAmount(def));
        }
        refreshDerived();
    }

    private static long demoBaseAmount(CollectionDef def) {
        List<CollectionCatalog.Tier> tiers = def.tiers();
        if (tiers.isEmpty()) {
            return 0L;
        }
        int targetIndex = tiers.size() > 1
                ? Math.floorMod(def.id().hashCode(), tiers.size() - 1)
                : 0;
        long low = targetIndex == 0 ? 0L : tiers.get(targetIndex - 1).amountRequired();
        long high = tiers.get(targetIndex).amountRequired();
        return low + (long) ((high - low) * 0.62D);
    }

    private void tickDemo(long now) {
        if (demoLastTickAt == 0L) {
            demoLastTickAt = now;
            return;
        }
        if (now - demoLastTickAt < 1000L) {
            return;
        }
        demoLastTickAt = now;
        CollectionDef def = trackedCollection();
        if (def == null) {
            return;
        }
        long amount = demoAmounts.getOrDefault(def.id(), 0L);
        CollectionCatalog.Tier next = def.nextTier(amount);
        if (next == null) {
            return;
        }
        long gap = next.amountRequired() - amount;
        long step = Math.max(1L, (long) Math.ceil(gap / 90.0D));
        demoAmounts.put(def.id(), Math.min(next.amountRequired(), amount + step));
    }

    // ------------------------------------------------------------------
    // Engine synchronisation
    // ------------------------------------------------------------------

    private void syncEngine(long now) {
        if (config.demoMode) {
            CollectionDef def = trackedCollection();
            if (def == null) {
                engine.clear();
                return;
            }
            long amount = demoAmounts.getOrDefault(def.id(), 0L);
            engine.configure(def, def.id(), "demo", false, config.rateWindowSeconds);
            engine.observe(amount, now);
            return;
        }
        if (activeProfile == null || profiles.isEmpty()) {
            engine.clear();
            return;
        }
        CollectionDef def = trackedCollection();
        if (def == null) {
            engine.clear();
            return;
        }
        long amount = amountFor(def.id());
        engine.configure(def, def.id(), activeProfile.profileId(), config.coopMode, config.rateWindowSeconds);
        engine.observe(amount, now);
    }

    private void saveConfig() {
        if (configPath != null) {
            config.save(configPath);
        }
    }
}
