package dev.speedymr.collectionstracker.tracking;

import dev.speedymr.collectionstracker.CollectionsTracker;
import dev.speedymr.collectionstracker.data.CollectionCatalog;
import dev.speedymr.collectionstracker.data.CollectionCatalog.CollectionDef;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live local collection estimator.
 *
 * <p>Tracks gains via two server-authoritative message sources only — no inventory
 * diffing. Inventory diffs are unreliable on SkyBlock because items arrive from
 * too many non-collection sources (AH, bazaar, chests, coop, etc.).</p>
 *
 * <ul>
 *   <li>Chat messages containing {@code (Collection)} — e.g. {@code +1 Wheat (Collection)}</li>
 *   <li>{@code [Sacks]} hover text — items deposited directly into sacks</li>
 * </ul>
 *
 * <p>Deltas sit on top of the last API total and are reconciled when a fresh
 * profile response arrives.</p>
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
    // [Sacks] hover line: "+3 Wheat (Agronomy Sack)"
    private static final Pattern SACK_PATTERN = Pattern.compile(
            " *([+-])([\\d,]+)\\s+(.+?)\\s+\\((.+)\\)");

    private final Map<String, String> nameToCollection = new HashMap<>();
    private final Set<String> catalogIds = new HashSet<>();
    private final Map<String, Long> deltas = new LinkedHashMap<>();

    private String lastActionBar = "";
    private long lastActionBarAt;

    // ------------------------------------------------------------------
    // Catalog
    // ------------------------------------------------------------------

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

    // ------------------------------------------------------------------
    // Delta accessors
    // ------------------------------------------------------------------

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
        lastActionBar = "";
        lastActionBarAt = 0L;
    }

    /** No-op — kept so callers don't need updating. */
    public void resetSnapshot() {
    }

    // ------------------------------------------------------------------
    // Message parsing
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

            // [Sacks] — items deposited to sacks, amounts in hover text.
            if (plain.startsWith("[Sacks]")) {
                handleSackMessage(message, now);
                return;
            }

            // Action bar: dedupe identical consecutive packets (server resends every tick).
            if (overlay) {
                if (plain.equals(lastActionBar) && now - lastActionBarAt < 250L) {
                    return;
                }
                lastActionBar = plain;
                lastActionBarAt = now;
            }

            // Only parse messages that explicitly reference a collection gain.
            // This guards against false positives from skill XP and other chat noise.
            String lower = plain.toLowerCase(Locale.ROOT);
            if (!lower.contains("collection")) {
                return;
            }

            // Run both patterns but guard against double-counting: GAIN_PATTERN fires on
            // "+1 Wheat (Collection)" and COLLECTION_LINE_PATTERN fires on "Wheat Collection: +1".
            // Both can appear in the same string, so we dedupe by tracking what we've already added
            // within this single message invocation.
            Map<String, Long> thisMessage = new HashMap<>();
            collectGains(GAIN_PATTERN, plain, 1, 2, thisMessage);
            collectGains(COLLECTION_LINE_PATTERN, plain, 2, 1, thisMessage);
            for (Map.Entry<String, Long> entry : thisMessage.entrySet()) {
                addDelta(entry.getKey(), entry.getValue(), now);
            }
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.debug("Local tracker ignored message: {}", exception.getMessage());
        }
    }

    private void collectGains(Pattern pattern, String plain, int amountGroup, int itemGroup,
                               Map<String, Long> accumulator) {
        Matcher matcher = pattern.matcher(plain);
        while (matcher.find()) {
            Long amount = parseAmount(matcher.group(amountGroup));
            String itemName = matcher.group(itemGroup);
            if (amount == null || amount <= 0L || itemName == null) {
                continue;
            }
            String id = collectionForName(itemName);
            if (id != null) {
                accumulator.merge(id, amount, Long::max); // take the larger match, not the sum
            }
        }
    }

    private void handleSackMessage(Component message, long now) {
        // The same hover text is attached to several nodes of the message (root + siblings),
        // so collect unique hover texts only — otherwise every item line is counted twice.
        Set<String> hovers = new LinkedHashSet<>();
        collectHoverTexts(message, 0, hovers);
        Map<String, Long> gains = new LinkedHashMap<>();
        for (String hover : hovers) {
            if (hover == null || hover.isBlank()) {
                continue;
            }
            Matcher matcher = SACK_PATTERN.matcher(hover);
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
                    gains.merge(id, amount, Long::sum);
                }
            }
        }
        for (Map.Entry<String, Long> gain : gains.entrySet()) {
            addDelta(gain.getKey(), gain.getValue(), now);
        }
        if (!gains.isEmpty()) {
            CollectionsTracker.LOGGER.info("[CollectionsTracker][SacksTrack] {} -> {}", message.getString(), gains);
        }
    }

    private static void collectHoverTexts(Component component, int depth, Set<String> out) {
        if (component == null || depth > 12) {
            return;
        }
        Style style = component.getStyle();
        if (style != null) {
            HoverEvent hover = style.getHoverEvent();
            if (hover != null && hover.action() == HoverEvent.Action.SHOW_TEXT
                    && hover instanceof HoverEvent.ShowText showText) {
                String plain = ChatFormatting.stripFormatting(showText.value().getString());
                if (!plain.isBlank()) {
                    out.add(plain);
                }
            }
        }
        for (Component sibling : component.getSiblings()) {
            collectHoverTexts(sibling, depth + 1, out);
        }
    }

    // ------------------------------------------------------------------
    // GUI sync (collections browser)
    // ------------------------------------------------------------------

    /**
     * Called when the player has the collections detail screen open and we can
     * read the exact server-side total directly from the item lore. The value
     * is used to set a confirmed floor: delta = max(0, guiValue - apiBase).
     * This is more accurate than accumulating chat events and fires immediately
     * rather than waiting for the next 180-second API poll.
     *
     * @param collectionId the catalog collection ID (e.g. {@code "WHEAT"})
     * @param guiValue     the exact total shown in the GUI lore
     * @param apiBase      the last known API total for this collection (may be 0 if unknown)
     */
    public void syncFromGui(String collectionId, long guiValue, long apiBase) {
        if (collectionId == null || guiValue < 0L) {
            return;
        }
        if (!catalogIds.isEmpty() && !catalogIds.contains(collectionId)) {
            return;
        }
        // The delta is what the GUI shows beyond the last API baseline.
        long newDelta = Math.max(0L, guiValue - apiBase);
        if (newDelta == 0L) {
            deltas.remove(collectionId);
        } else {
            deltas.put(collectionId, newDelta);
        }
    }

    // ------------------------------------------------------------------
    // API reconciliation
    // ------------------------------------------------------------------

    /**
     * Folds a fresh API response into the local deltas. Growth the API already accounts for
     * is subtracted from local deltas; if the API total dropped the delta is discarded.
     * Switching profiles discards everything.
     */
    public void reconcile(Map<String, Long> previousApi, Map<String, Long> freshApi,
                          boolean sameProfile, boolean demoMode) {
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
    // Helpers
    // ------------------------------------------------------------------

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
