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

    // GUI diagnostics (dump full screen/menu contents when they change)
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
     * <p>Hypixel's collection detail GUI has a title like "Wheat Collection" and each
     * displayed item's lore contains a line like "Your Collection: 1,234,567".</p>
     */
    public void onScreenOpen(net.minecraft.client.gui.screens.Screen screen) {
        String title = net.minecraft.ChatFormatting.stripFormatting(screen.getTitle() == null ? "" : screen.getTitle().getString()).trim();
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] onScreenOpen class={} title='{}'",
                screen.getClass().getName(), title);
        if (config.demoMode || !config.liveTracking) {
            return;
        }
        if (!(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> cs)) {
            return;
        }
        // Only parse screens that look like a Hypixel collection GUI.
        // The index screen title is "Collections"; detail screens are e.g. "Wheat Collection".
        if (!title.toLowerCase(java.util.Locale.ROOT).contains("collection")) {
            return;
        }
        pending.offer(() -> {
            if (config.demoMode || !config.liveTracking) {
                return;
            }
            try {
                for (net.minecraft.world.inventory.Slot slot : cs.getMenu().slots) {
                    net.minecraft.world.item.ItemStack stack = slot.getItem();
                    if (stack.isEmpty()) {
                        continue;
                    }
                    parseCollectionSlot(stack);
                }
            } catch (Exception ex) {
                CollectionsTracker.LOGGER.debug("Collection GUI scan failed: {}", ex.getMessage());
            }
        });
    }

    private static final java.util.regex.Pattern GUI_AMOUNT_PATTERN = java.util.regex.Pattern.compile(
            "(?i)(?:your\\s+)?collection(?:\\s+amount)?\\s*:\\s*([\\d,]+)");

    private void parseCollectionSlot(ItemStack stack) {
        // Item name is the collection name (e.g. "Wheat").
        String itemName = ChatFormatting.stripFormatting(stack.getHoverName().getString()).trim();
        if (itemName.isEmpty()) {
            return;
        }
        String exactId = catalog.findByName(itemName);
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiScan] item='{}' catalogId='{}'", itemName, exactId);
        // Look for "Your Collection: 1,234,567" (or variants) in the lore.
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) {
            CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiScan] item='{}' has no lore", itemName);
            return;
        }
        for (Component line : lore.lines()) {
            String plain = ChatFormatting.stripFormatting(line.getString()).trim();
            java.util.regex.Matcher m = GUI_AMOUNT_PATTERN.matcher(plain);
            if (!m.find()) {
                continue;
            }
            Long amount = LocalCollectionTracker.parseAmount(m.group(1));
            if (amount == null || amount < 0L) {
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiScan] item='{}' lore='{}' bad amount '{}'",
                        itemName, plain, m.group(1));
                continue;
            }
            // Map item name to collection ID.
            String collectionId = catalog.findByName(itemName);
            if (collectionId == null) {
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiScan] item='{}' amount={} but no catalog match",
                        itemName, amount);
                continue;
            }
            long apiBase = activeCollections.getOrDefault(collectionId, 0L);
            localTracker.syncFromGui(collectionId, amount, apiBase);
            CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiScan] SYNC {} = {} (api base {})",
                    collectionId, amount, apiBase);
        }
    }

    /** Diagnostic + sync pass over the open screen; logs full GUI contents when they change. */
    private void scanOpenGui(Minecraft minecraft) {
        Screen screen = McCompat.screen(minecraft);
        if (screen != lastGuiScreen) {
            lastGuiScreen = screen;
            lastGuiSignature = "";
            lastGuiScanAt = 0L;
            if (screen == null) {
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] Screen closed");
            }
        }
        if (screen == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastGuiScanAt < 100L) {
            return;
        }
        lastGuiScanAt = now;
        if (!(screen instanceof AbstractContainerScreen<?> cs)) {
            if (!"noncontainer".equals(lastGuiSignature)) {
                lastGuiSignature = "noncontainer";
                String title = ChatFormatting.stripFormatting(screen.getTitle() == null ? "" : screen.getTitle().getString());
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] screenClass={} title='{}' (not a container screen)",
                        screen.getClass().getName(), title);
            }
            return;
        }
        try {
            String signature = guiSignature(cs);
            if (!signature.equals(lastGuiSignature)) {
                lastGuiSignature = signature;
                dumpContainerScreen(cs);
                maybeScanCollectionScreen(cs);
            }
        } catch (Exception ex) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker][GuiDump] Failed to inspect container screen: {}", ex.toString());
        }
    }

    private static String guiSignature(AbstractContainerScreen<?> cs) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(cs.getClass().getName()).append('|').append(cs.getTitle().getString());
        for (Slot slot : cs.getMenu().slots) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                sb.append("|e");
            } else {
                sb.append('|').append(stack.getItem()).append('x').append(stack.getCount())
                        .append('~').append(stack.getHoverName().getString())
                        .append('~').append(stack.getComponents());
            }
        }
        return sb.toString();
    }

    private void dumpContainerScreen(AbstractContainerScreen<?> cs) {
        String rawTitle = cs.getTitle() == null ? "" : cs.getTitle().getString();
        String title = ChatFormatting.stripFormatting(rawTitle).trim();
        var menu = cs.getMenu();
        List<Slot> slots = menu.slots;
        int nonEmpty = 0;
        for (Slot slot : slots) {
            if (!slot.getItem().isEmpty()) {
                nonEmpty++;
            }
        }
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] === BEGIN GUI DUMP ===");
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] screenClass={} titleRaw='{}' title='{}' width={} height={}",
                cs.getClass().getName(), rawTitle, title, cs.width, cs.height);
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] menuClass={} menuType={} containerId={} slotCount={} nonEmpty={}",
                menu.getClass().getName(), safeString(menu.getType()), menu.containerId, slots.size(), nonEmpty);
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] liveTracking={} demoMode={} onSkyBlock={} catalogEmpty={} selected='{}'",
                config.liveTracking, config.demoMode, onSkyBlock, catalog.isEmpty(), selectedCollectionId());
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] empty", i);
                continue;
            }
            String hoverRaw = stack.getHoverName().getString();
            String hover = ChatFormatting.stripFormatting(hoverRaw).trim();
            CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] item={} descId={} count={} hoverRaw='{}' hover='{}' catalogId='{}'",
                    i, safeString(stack.getItem()), stack.getItem().getDescriptionId(), stack.getCount(),
                    hoverRaw, hover, safeString(catalog.findByName(hover)));
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore == null || lore.lines().isEmpty()) {
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] lore=<none>", i);
            } else {
                List<Component> lines = lore.lines();
                CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] loreLineCount={}", i, lines.size());
                for (int j = 0; j < lines.size(); j++) {
                    String rawLine = lines.get(j).getString();
                    String plainLine = ChatFormatting.stripFormatting(rawLine).trim();
                    java.util.regex.Matcher matcher = GUI_AMOUNT_PATTERN.matcher(plainLine);
                    String matchInfo = matcher.find() ? ("MATCH amount=" + matcher.group(1)) : "no-match";
                    CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}].lore[{}] raw='{}' plain='{}' amountPattern={}",
                            i, j, rawLine, plainLine, matchInfo);
                }
            }
            CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] components={}", i, safeString(stack.getComponents()));
            CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] slot[{}] stack={}", i, safeString(stack));
        }
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiDump] === END GUI DUMP ===");
    }

    private void maybeScanCollectionScreen(AbstractContainerScreen<?> cs) {
        String title = ChatFormatting.stripFormatting(cs.getTitle() == null ? "" : cs.getTitle().getString()).trim();
        boolean isCollection = title.toLowerCase(Locale.ROOT).contains("collection");
        CollectionsTracker.LOGGER.info("[CollectionsTracker][GuiScan] title='{}' collectionScreen={} liveTracking={} demoMode={}",
                title, isCollection, config.liveTracking, config.demoMode);
        if (config.demoMode || !config.liveTracking || !isCollection) {
            return;
        }
        try {
            for (Slot slot : cs.getMenu().slots) {
                ItemStack stack = slot.getItem();
                if (!stack.isEmpty()) {
                    parseCollectionSlot(stack);
                }
            }
        } catch (Exception ex) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker][GuiScan] Collection GUI scan failed: {}", ex.toString());
        }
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
