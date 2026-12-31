package dev.speedymr.collectionstracker.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable snapshot of the Hypixel SkyBlock collection catalogue.
 * The same parser is used for the bundled snapshot and live API responses.
 */
public final class CollectionCatalog {
    private static final Pattern XP_PATTERN = Pattern.compile("\\+([\\d,]+)\\s+SkyBlock\\s+XP", Pattern.CASE_INSENSITIVE);
    private static final List<String> PREFERRED_CATEGORY_ORDER = List.of(
            "FARMING", "MINING", "COMBAT", "FORAGING", "FISHING", "RIFT"
    );

    public record Tier(int tier, long amountRequired, List<String> unlocks, long skyBlockXp) {
        public Tier {
            unlocks = List.copyOf(unlocks);
        }
    }

    public record CollectionDef(
            String id,
            String name,
            String categoryId,
            String categoryName,
            int maxTiers,
            List<Tier> tiers
    ) {
        public CollectionDef {
            tiers = List.copyOf(tiers);
        }

        /** Number of tiers whose requirement has been reached. */
        public int tierReached(long amount) {
            int reached = 0;
            for (Tier tier : tiers) {
                if (amount >= tier.amountRequired()) {
                    reached++;
                } else {
                    break;
                }
            }
            return reached;
        }

        /** Highest tier threshold at or below the supplied amount, or 0. */
        public long currentThreshold(long amount) {
            long threshold = 0L;
            for (Tier tier : tiers) {
                if (amount >= tier.amountRequired()) {
                    threshold = tier.amountRequired();
                } else {
                    break;
                }
            }
            return threshold;
        }

        /** The next locked tier, or {@code null} when the collection is maxed. */
        public Tier nextTier(long amount) {
            for (Tier tier : tiers) {
                if (amount < tier.amountRequired()) {
                    return tier;
                }
            }
            return null;
        }

        /** Total SkyBlock XP granted by this collection at the supplied amount. */
        public long skyBlockXpAt(long amount) {
            long xp = 0L;
            for (Tier tier : tiers) {
                if (amount >= tier.amountRequired()) {
                    xp += tier.skyBlockXp();
                } else {
                    break;
                }
            }
            return xp;
        }

        public float progress(long amount) {
            Tier next = nextTier(amount);
            if (next == null) {
                return 1.0F;
            }
            long base = currentThreshold(amount);
            long span = next.amountRequired() - base;
            if (span <= 0L) {
                return 1.0F;
            }
            float value = (float) ((amount - base) / (double) span);
            return Math.max(0.0F, Math.min(1.0F, value));
        }
    }

    public record Category(String id, String name, List<CollectionDef> items) {
        public Category {
            items = List.copyOf(items);
        }
    }

    public static final CollectionCatalog EMPTY = new CollectionCatalog(List.of(), List.of(), 0L, "unknown");

    private final List<CollectionDef> collections;
    private final List<Category> categories;
    private final Map<String, CollectionDef> byId;
    private final Map<String, String> byNameLower; // lowercase name → collection id
    private final long lastUpdated;
    private final String version;

    private CollectionCatalog(List<CollectionDef> collections, List<Category> categories, long lastUpdated, String version) {
        this.collections = List.copyOf(collections);
        this.categories = List.copyOf(categories);
        Map<String, CollectionDef> index = new LinkedHashMap<>();
        Map<String, String> nameIndex = new LinkedHashMap<>();
        for (CollectionDef def : collections) {
            index.put(def.id(), def);
            nameIndex.put(def.name().toLowerCase(java.util.Locale.ROOT), def.id());
        }
        this.byId = Collections.unmodifiableMap(index);
        this.byNameLower = Collections.unmodifiableMap(nameIndex);
        this.lastUpdated = lastUpdated;
        this.version = version;
    }

    public List<CollectionDef> collections() {
        return collections;
    }

    public List<Category> categories() {
        return categories;
    }

    public CollectionDef find(String id) {
        return id == null ? null : byId.get(id);
    }

    /** Returns the collection ID for the given display name (case-insensitive), or {@code null} if not found. */
    public String findByName(String name) {
        return name == null ? null : byNameLower.get(name.toLowerCase(java.util.Locale.ROOT));
    }

    public long lastUpdated() {
        return lastUpdated;
    }

    public String version() {
        return version;
    }

    public boolean isEmpty() {
        return collections.isEmpty();
    }

    public String defaultCollectionId() {
        if (byId.containsKey("WHEAT")) {
            return "WHEAT";
        }
        return collections.isEmpty() ? "WHEAT" : collections.get(0).id();
    }

    public static CollectionCatalog fromResource(String resourcePath) {
        try (InputStream stream = CollectionCatalog.class.getResourceAsStream(resourcePath)) {
            if (stream == null) {
                return EMPTY;
            }
            try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                JsonElement element = com.google.gson.JsonParser.parseReader(reader);
                if (!element.isJsonObject()) {
                    return EMPTY;
                }
                return parse(element.getAsJsonObject());
            }
        } catch (Exception exception) {
            return EMPTY;
        }
    }

    public static CollectionCatalog parse(JsonObject root) {
        JsonObject collectionsObject = root;
        if (root.has("collections") && root.get("collections").isJsonObject()) {
            collectionsObject = root.getAsJsonObject("collections");
        }

        List<Category> categories = new ArrayList<>();
        List<CollectionDef> all = new ArrayList<>();
        for (String categoryId : orderedCategoryIds(collectionsObject)) {
            JsonElement categoryElement = collectionsObject.get(categoryId);
            if (categoryElement == null || !categoryElement.isJsonObject()) {
                continue;
            }
            JsonObject categoryObject = categoryElement.getAsJsonObject();
            String categoryName = stringOr(categoryObject, "name", titleCase(categoryId));
            JsonObject itemsObject = categoryObject.has("items") && categoryObject.get("items").isJsonObject()
                    ? categoryObject.getAsJsonObject("items") : new JsonObject();

            List<CollectionDef> items = new ArrayList<>();
            for (Map.Entry<String, JsonElement> entry : itemsObject.entrySet()) {
                if (!entry.getValue().isJsonObject()) {
                    continue;
                }
                CollectionDef def = parseCollection(entry.getKey(), entry.getValue().getAsJsonObject(), categoryId, categoryName);
                items.add(def);
                all.add(def);
            }
            categories.add(new Category(categoryId, categoryName, items));
        }

        long lastUpdated = longOr(root, "lastUpdated", 0L);
        String version = stringOr(root, "version", "unknown");
        return new CollectionCatalog(all, categories, lastUpdated, version);
    }

    private static CollectionDef parseCollection(String id, JsonObject object, String categoryId, String categoryName) {
        String name = stringOr(object, "name", titleCase(id));
        List<Tier> tiers = new ArrayList<>();
        JsonArray tierArray = object.has("tiers") && object.get("tiers").isJsonArray()
                ? object.getAsJsonArray("tiers") : new JsonArray();
        int fallbackTier = 0;
        for (JsonElement tierElement : tierArray) {
            if (!tierElement.isJsonObject()) {
                continue;
            }
            fallbackTier++;
            JsonObject tierObject = tierElement.getAsJsonObject();
            int tierNumber = (int) longOr(tierObject, "tier", fallbackTier);
            long required = longOr(tierObject, "amountRequired", 0L);
            List<String> unlocks = new ArrayList<>();
            long xp = 0L;
            if (tierObject.has("unlocks") && tierObject.get("unlocks").isJsonArray()) {
                for (JsonElement unlockElement : tierObject.getAsJsonArray("unlocks")) {
                    if (unlockElement == null || unlockElement.isJsonNull()) {
                        continue;
                    }
                    String unlock = unlockElement.getAsString();
                    unlocks.add(unlock);
                    Matcher matcher = XP_PATTERN.matcher(unlock);
                    if (matcher.find()) {
                        try {
                            xp += Long.parseLong(matcher.group(1).replace(",", ""));
                        } catch (NumberFormatException ignored) {
                            // Ignore malformed XP amounts from future API changes.
                        }
                    }
                }
            }
            tiers.add(new Tier(tierNumber, required, unlocks, xp));
        }
        tiers.sort((left, right) -> {
            int byAmount = Long.compare(left.amountRequired(), right.amountRequired());
            return byAmount != 0 ? byAmount : Integer.compare(left.tier(), right.tier());
        });
        int maxTiers = (int) longOr(object, "maxTiers", tiers.size());
        return new CollectionDef(id, name, categoryId, categoryName, maxTiers, tiers);
    }

    private static List<String> orderedCategoryIds(JsonObject object) {
        List<String> ids = new ArrayList<>();
        for (String preferred : PREFERRED_CATEGORY_ORDER) {
            if (object.has(preferred) && object.get(preferred).isJsonObject()) {
                ids.add(preferred);
            }
        }
        for (String existing : object.keySet()) {
            if (!ids.contains(existing) && object.get(existing).isJsonObject()) {
                ids.add(existing);
            }
        }
        return ids;
    }

    private static String titleCase(String id) {
        StringBuilder builder = new StringBuilder();
        for (String part : id.toLowerCase(java.util.Locale.ROOT).split("_")) {
            if (part.isEmpty()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append(' ');
            }
            builder.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return builder.isEmpty() ? id : builder.toString();
    }

    private static String stringOr(JsonObject object, String key, String fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            return element.getAsString();
        } catch (Exception exception) {
            return fallback;
        }
    }

    private static long longOr(JsonObject object, String key, long fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            return element.getAsLong();
        } catch (Exception exception) {
            return fallback;
        }
    }
}
