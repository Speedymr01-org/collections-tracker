package dev.speedymr.collectionstracker.tracking;

import dev.speedymr.collectionstracker.CollectionsTracker;
import dev.speedymr.collectionstracker.data.CollectionCatalog;
import dev.speedymr.collectionstracker.data.CollectionCatalog.CollectionDef;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live local collection estimator. Hypixel applies farming/mining/foraging fortune
 * server-side before items reach the client, so counting the items the client actually
 * receives already includes fortune multipliers and overkill drops.
 *
 * <p>Two local sources feed the running delta:</p>
 * <ul>
 *   <li>inventory slot diffs (items picked up), and</li>
 *   <li>chat / action-bar / {@code [Sacks]} messages (items routed straight to sacks or
 *       collections reported by the server).</li>
 * </ul>
 *
 * <p>The deltas are layered on top of the last Hypixel API total and reconciled whenever
 * a fresh profile response arrives, so local drift can never accumulate forever.</p>
 */
public final class LocalCollectionTracker {
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("wheat seeds", "SEEDS"),
            Map.entry("seeds", "SEEDS"),
            Map.entry("cocoa beans", "INK_SACK:3"),
            Map.entry("lapis lazuli", "INK_SACK:4"),
            Map.entry("lily pad", "WATER_LILY"),
            Map.entry("ink sac", "INK_SACK"),
            Map.entry("cod", "RAW_FISH"),
            Map.entry("raw cod", "RAW_FISH"),
            Map.entry("raw fish", "RAW_FISH"),
            Map.entry("salmon", "RAW_FISH:1"),
            Map.entry("raw salmon", "RAW_FISH:1"),
            Map.entry("tropical fish", "RAW_FISH:2"),
            Map.entry("pufferfish", "RAW_FISH:3"),
            Map.entry("sunflower", "DOUBLE_PLANT"),
            Map.entry("red sand", "SAND:1"),
            Map.entry("gunpowder", "SULPHUR"),
            Map.entry("slimeball", "SLIME_BALL"),
            Map.entry("brown mushroom", "MUSHROOM_COLLECTION"),
            Map.entry("red mushroom", "MUSHROOM_COLLECTION"),
            Map.entry("mushroom", "MUSHROOM_COLLECTION"),
            Map.entry("wool", "INK_SACK"),
            Map.entry("oak wood", "LOG"),
            Map.entry("spruce wood", "LOG:1"),
            Map.entry("birch wood", "LOG:2"),
            Map.entry("jungle wood", "LOG:3"),
            Map.entry("acacia wood", "LOG_2"),
            Map.entry("dark oak wood", "LOG_2:1")
    );

    // "+1 Wheat (Collection)" or "+12.5 Wheat (Collection)"
    private static final Pattern GAIN_PATTERN = Pattern.compile(
            "(?i)\\+([\\d,]+(?:\\.\\d+)?\\s*[kKmMbB]?)\\s+([A-Za-z' ]+?)\\s*\\((?:[^)]*Collection[^)]*)\\)");
    // "Wheat Collection: +1" / "Wheat Collection +1"
    private static final Pattern COLLECTION_LINE_PATTERN = Pattern.compile(
            "(?i)([A-Za-z' ]+?)\\s+Collection\\s*[:\\-]?\\s*\\+([\\d,]+(?:\\.\\d+)?\\s*[kKmMbB]?)");
    // "Wheat: +1 (1,234/5,000)" or "+1 Wheat (1,234/5,000)"
    private static final Pattern PROGRESS_PATTERN = Pattern.compile(
            "(?i)\\+([\\d,]+(?:\\.\\d+)?\\s*[kKmMbB]?)\\s+([A-Za-z' ]+?)\\s*\\([\\d,.]+\\s*[kKmMbB]?\\s*/\\s*[\\d,.]+\\s*[kKmMbB]?\\)");
    // [Sacks] hover line: "+3 Wheat (Agronomy Sack)"
    private static final Pattern SACK_PATTERN = Pattern.compile(
            " *([+-])([\\d,]+)\\s+(.+?)\\s+\\((.+)\\)");

    private final Map<String, String> nameToCollection = new HashMap<>();
    private final Set<String> catalogIds = new HashSet<>();
    private final Map<String, Long> deltas = new LinkedHashMap<>();
    private final Map<String, Long> inventoryCounts = new HashMap<>();
    private final Map<String, Long> scratchCounts = new HashMap<>();

    private ClientLevel lastLevel;
    private UUID lastPlayer;
    private boolean baselineReady;
    private String lastActionBar = "";
    private long lastActionBarAt;

    public void updateCatalog(CollectionCatalog catalog) {
        nameToCollection.clear();
        catalogIds.clear();
        nameToCollection.putAll(ALIASES);
        if (catalog == null) {
            return;
        }
        for (CollectionDef def : catalog.collections()) {
            catalogIds.add(def.id());
            String key = normalize(def.name());
            if (!key.isEmpty()) {
                nameToCollection.put(key, def.id());
            }
        }
        deltas.keySet().removeIf(id -> !catalogIds.isEmpty() && !catalogIds.contains(id));
    }

    public long delta(String collectionId) {
        if (collectionId == null) {
            return 0L;
        }
        Long value = deltas.get(collectionId);
        return value == null ? 0L : value;
    }

    public Map<String, Long> deltas() {
        return Map.copyOf(deltas);
    }

    public void resetAll() {
        deltas.clear();
        inventoryCounts.clear();
        scratchCounts.clear();
        lastLevel = null;
        lastPlayer = null;
        baselineReady = false;
        lastActionBar = "";
        lastActionBarAt = 0L;
    }

    public void resetSnapshot() {
        inventoryCounts.clear();
        lastLevel = null;
        lastPlayer = null;
        baselineReady = false;
    }

    // ------------------------------------------------------------------
    // Chat / action bar / sacks
    // ------------------------------------------------------------------

    /** Called from loader message events (Fabric message API / Forge system message event). */
    public void onMessage(Component message, boolean overlay, long now) {
        if (message == null) {
            return;
        }
        try {
            String plain = ChatFormatting.stripFormatting(message.getString()).trim();
            if (plain.isEmpty()) {
                return;
            }
            if (plain.startsWith("[Sacks]")) {
                handleSackMessage(message, now);
                return;
            }
            if (overlay) {
                if (plain.equals(lastActionBar) && now - lastActionBarAt < 250L) {
                    return;
                }
                lastActionBar = plain;
                lastActionBarAt = now;
            } else if (!plain.toLowerCase(Locale.ROOT).contains("collection")) {
                return;
            }
            boolean mentionCollection = plain.toLowerCase(Locale.ROOT).contains("collection");
            if (mentionCollection) {
                parseGain(GAIN_PATTERN, plain, 1, 2, now);
                parseGain(COLLECTION_LINE_PATTERN, plain, 2, 1, now);
            }
            if (overlay) {
                parseGain(PROGRESS_PATTERN, plain, 1, 2, now);
            }
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.debug("Local tracker ignored message: {}", exception.getMessage());
        }
    }

    private void parseGain(Pattern pattern, String plain, int amountGroup, int itemGroup, long now) {
        Matcher matcher = pattern.matcher(plain);
        while (matcher.find()) {
            Long amount = parseAmount(matcher.group(amountGroup));
            String itemName = matcher.group(itemGroup);
            if (amount == null || amount <= 0L || itemName == null) {
                continue;
            }
            String id = collectionForName(itemName);
            if (id != null) {
                addDelta(id, amount, now);
            }
        }
    }

    private void handleSackMessage(Component message, long now) {
        java.util.List<String> hovers = new java.util.ArrayList<>();
        collectHoverTexts(message, 0, hovers);
        if (hovers.isEmpty()) {
            return;
        }
        for (String hover : hovers) {
            if (hover == null || hover.isBlank()) {
                continue;
            }
            String plain = ChatFormatting.stripFormatting(hover);
            Matcher matcher = SACK_PATTERN.matcher(plain);
            while (matcher.find()) {
                if (!"+".equals(matcher.group(1))) {
                    continue;
                }
                Long amount = parseAmount(matcher.group(2));
                String itemName = matcher.group(3);
                if (amount == null || amount <= 0L || itemName == null) {
                    continue;
                }
                String id = collectionForName(itemName);
                if (id != null) {
                    addDelta(id, amount, now);
                }
            }
        }
    }

    private static void collectHoverTexts(Component component, int depth, java.util.List<String> out) {
        if (component == null || depth > 12) {
            return;
        }
        Style style = component.getStyle();
        if (style != null) {
            HoverEvent hover = style.getHoverEvent();
            if (hover != null && hover.action() == HoverEvent.Action.SHOW_TEXT
                    && hover instanceof HoverEvent.ShowText showText) {
                out.add(showText.value().getString());
            }
        }
        for (Component sibling : component.getSiblings()) {
            collectHoverTexts(sibling, depth + 1, out);
        }
    }

    // ------------------------------------------------------------------
    // Inventory diffing
    // ------------------------------------------------------------------

    public void tick(Minecraft minecraft, long now) {
        if (minecraft == null || minecraft.player == null || minecraft.level == null) {
            resetSnapshot();
            return;
        }
        Player player = minecraft.player;
        ClientLevel level = minecraft.level;
        UUID playerId = player.getUUID();
        if (level != lastLevel || !playerId.equals(lastPlayer)) {
            inventoryCounts.clear();
            baselineReady = false;
            lastLevel = level;
            lastPlayer = playerId;
        }

        boolean containerOpen = player.containerMenu != null && player.containerMenu != player.inventoryMenu;
        Inventory inventory = player.getInventory();
        scratchCounts.clear();
        int size = inventory.getContainerSize();
        for (int slot = 0; slot < size; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            String id = collectionForStack(stack);
            if (id != null) {
                scratchCounts.merge(id, (long) stack.getCount(), Long::sum);
            }
        }
        if (!containerOpen && baselineReady) {
            for (Map.Entry<String, Long> entry : scratchCounts.entrySet()) {
                long previous = inventoryCounts.getOrDefault(entry.getKey(), 0L);
                long current = entry.getValue();
                if (current > previous) {
                    addDelta(entry.getKey(), current - previous, now);
                }
            }
        }
        // While a container is open the inventory changes are not collection pickups
        // (buying, moving items), so they silently roll into the baseline.
        inventoryCounts.clear();
        inventoryCounts.putAll(scratchCounts);
        baselineReady = true;
    }

    private String collectionForStack(ItemStack stack) {
        String display = stack.getHoverName().getString();
        String id = collectionForName(display);
        if (id != null) {
            return id;
        }
        // Fall back to the vanilla item name only when it is not an enchanted/custom variant.
        try {
            String lower = normalize(display);
            if (lower.startsWith("enchanted ") || lower.startsWith("super ") || lower.startsWith("tight ")
                    || lower.startsWith("dense ") || lower.startsWith("greater ") || lower.startsWith("perfect ")
                    || lower.startsWith("hyper ") || lower.startsWith("recombobulated ")) {
                return null;
            }
            String path = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            return nameToCollection.get(path.replace('_', ' '));
        } catch (Exception ignored) {
            return null;
        }
    }

    private String collectionForName(String rawName) {
        String key = normalize(rawName);
        if (key.isEmpty()) {
            return null;
        }
        if (key.startsWith("enchanted ") || key.startsWith("super ") || key.startsWith("tight ")
                || key.startsWith("dense ") || key.startsWith("greater ") || key.startsWith("perfect ")
                || key.startsWith("hyper ") || key.startsWith("recombobulated ")) {
            return null;
        }
        String direct = nameToCollection.get(key);
        if (direct != null) {
            return direct;
        }
        // Strip trailing plural or quantity qualifiers occasionally sent by Hypixel.
        if (key.endsWith("s")) {
            String singular = nameToCollection.get(key.substring(0, key.length() - 1));
            if (singular != null) {
                return singular;
            }
        }
        return null;
    }

    private void addDelta(String collectionId, long amount, long now) {
        if (collectionId == null || amount <= 0L) {
            return;
        }
        if (!catalogIds.isEmpty() && !catalogIds.contains(collectionId)) {
            return;
        }
        deltas.merge(collectionId, amount, Long::sum);
    }

    // ------------------------------------------------------------------
    // API reconciliation
    // ------------------------------------------------------------------

    /**
     * Folds a fresh API response into the local deltas. For the same profile, whatever the
     * API reports as growth already includes any locally counted gains, so that amount is
     * subtracted from the local delta; if the API total dropped (profile reset or admin
     * change) the local delta is dropped too. Switching profiles discards everything.
     */
    public void reconcile(Map<String, Long> previousApi, Map<String, Long> freshApi, boolean sameProfile, boolean demoMode) {
        if (demoMode || !sameProfile) {
            deltas.clear();
            return;
        }
        if (deltas.isEmpty()) {
            return;
        }
        Map<String, Long> oldMap = previousApi == null ? Map.of() : previousApi;
        Map<String, Long> newMap = freshApi == null ? Map.of() : freshApi;
        deltas.entrySet().removeIf(entry -> {
            String id = entry.getKey();
            long oldValue = oldMap.getOrDefault(id, 0L);
            long newValue = newMap.getOrDefault(id, 0L);
            if (newValue < oldValue) {
                return true;
            }
            long covered = newValue - oldValue;
            long remaining = entry.getValue() - covered;
            if (remaining <= 0L) {
                return true;
            }
            entry.setValue(remaining);
            return false;
        });
    }

    // ------------------------------------------------------------------
    // Parsing helpers
    // ------------------------------------------------------------------

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9' ]+", " ").replaceAll("\\s+", " ").trim();
    }

    public static Long parseAmount(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim().replace(",", "").replace(" ", "");
        if (text.isEmpty()) {
            return null;
        }
        double multiplier = 1.0D;
        char last = Character.toLowerCase(text.charAt(text.length() - 1));
        if (last == 'k') {
            multiplier = 1_000.0D;
            text = text.substring(0, text.length() - 1);
        } else if (last == 'm') {
            multiplier = 1_000_000.0D;
            text = text.substring(0, text.length() - 1);
        } else if (last == 'b') {
            multiplier = 1_000_000_000.0D;
            text = text.substring(0, text.length() - 1);
        }
        try {
            return Math.max(0L, Math.round(Double.parseDouble(text) * multiplier));
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
