package dev.speedymr.collectionstracker.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Parsed view of a Hypixel {@code /v2/skyblock/profiles} response. */
public final class SkyBlockProfiles {
    public record Profile(
            String profileId,
            String name,
            String gameMode,
            boolean selected,
            Map<String, Map<String, Long>> memberCollections
    ) {
        public Profile {
            memberCollections = Collections.unmodifiableMap(new LinkedHashMap<>(memberCollections));
        }

        public boolean isCoop() {
            return memberCollections.size() > 1;
        }

        public String displayName() {
            String base = name == null || name.isBlank() ? profileId : name;
            if (gameMode != null && !gameMode.isBlank() && !"normal".equalsIgnoreCase(gameMode)) {
                return base + " (" + capitalize(gameMode) + ")";
            }
            return base;
        }

        private static String capitalize(String input) {
            if (input.isEmpty()) {
                return input;
            }
            return Character.toUpperCase(input.charAt(0)) + input.substring(1).toLowerCase(Locale.ROOT);
        }
    }

    private static final SkyBlockProfiles EMPTY = new SkyBlockProfiles(List.of());

    private final List<Profile> profiles;

    private SkyBlockProfiles(List<Profile> profiles) {
        this.profiles = List.copyOf(profiles);
    }

    public static SkyBlockProfiles empty() {
        return EMPTY;
    }

    public List<Profile> profiles() {
        return profiles;
    }

    public boolean isEmpty() {
        return profiles.isEmpty();
    }

    /**
     * Chooses the active profile: the explicitly selected profile id, otherwise the
     * profile flagged {@code selected} by Hypixel, otherwise the first profile.
     */
    public Profile resolve(String preferredProfileId) {
        if (profiles.isEmpty()) {
            return null;
        }
        if (preferredProfileId != null && !preferredProfileId.isBlank()) {
            for (Profile profile : profiles) {
                if (profile.profileId().equals(preferredProfileId)) {
                    return profile;
                }
            }
        }
        for (Profile profile : profiles) {
            if (profile.selected()) {
                return profile;
            }
        }
        return profiles.get(0);
    }

    /**
     * Returns collection amounts for a profile.
     * <p>Co-op mode sums every member's contribution, matching the profile-wide collection
     * total shown in-game. Personal mode uses only the local player's contribution.</p>
     */
    public static Map<String, Long> collectionFor(Profile profile, String playerUuidNoDashes, boolean coop) {
        if (profile == null) {
            return Map.of();
        }
        if (!coop) {
            Map<String, Long> personal = profile.memberCollections().get(playerUuidNoDashes);
            return personal == null ? Map.of() : personal;
        }
        Map<String, Long> totals = new LinkedHashMap<>();
        for (Map<String, Long> member : profile.memberCollections().values()) {
            for (Map.Entry<String, Long> entry : member.entrySet()) {
                totals.merge(entry.getKey(), entry.getValue(), Long::sum);
            }
        }
        return Collections.unmodifiableMap(totals);
    }

    public static SkyBlockProfiles parse(JsonObject root) {
        JsonElement success = root.get("success");
        if (success != null && success.isJsonPrimitive() && !success.getAsBoolean()) {
            throw new IllegalArgumentException(causeOr(root, "Hypixel returned an unsuccessful response."));
        }
        JsonElement profilesElement = root.get("profiles");
        if (profilesElement == null || !profilesElement.isJsonArray()) {
            return EMPTY;
        }
        List<Profile> parsed = new ArrayList<>();
        for (JsonElement element : profilesElement.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject profileObject = element.getAsJsonObject();
            String profileId = stringOr(profileObject, "profile_id", "");
            String cuteName = stringOr(profileObject, "cute_name", "");
            String gameMode = stringOr(profileObject, "game_mode", "");
            boolean selected = booleanOr(profileObject, "selected", false);

            Map<String, Map<String, Long>> members = new LinkedHashMap<>();
            JsonElement membersElement = profileObject.get("members");
            if (membersElement != null && membersElement.isJsonObject()) {
                for (Map.Entry<String, JsonElement> memberEntry : membersElement.getAsJsonObject().entrySet()) {
                    if (!memberEntry.getValue().isJsonObject()) {
                        continue;
                    }
                    JsonObject memberObject = memberEntry.getValue().getAsJsonObject();
                    JsonElement collectionElement = memberObject.get("collection");
                    if (collectionElement == null || !collectionElement.isJsonObject()) {
                        collectionElement = memberObject.get("collections");
                    }
                    Map<String, Long> collection = new LinkedHashMap<>();
                    if (collectionElement != null && collectionElement.isJsonObject()) {
                        for (Map.Entry<String, JsonElement> entry : collectionElement.getAsJsonObject().entrySet()) {
                            Long amount = asLong(entry.getValue());
                            if (amount != null) {
                                collection.put(entry.getKey(), Math.max(0L, amount));
                            }
                        }
                    }
                    String normalizedUuid = memberEntry.getKey().replace("-", "").toLowerCase(Locale.ROOT);
                    members.put(normalizedUuid, Collections.unmodifiableMap(collection));
                }
            }
            parsed.add(new Profile(profileId, cuteName, gameMode, selected, members));
        }
        return new SkyBlockProfiles(parsed);
    }

    private static String causeOr(JsonObject root, String fallback) {
        String cause = stringOr(root, "cause", "");
        if (cause.isBlank()) {
            cause = stringOr(root, "message", "");
        }
        return cause.isBlank() ? fallback : cause;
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

    private static boolean booleanOr(JsonObject object, String key, boolean fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            return element.getAsBoolean();
        } catch (Exception exception) {
            return fallback;
        }
    }

    private static Long asLong(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        try {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
                return element.getAsLong();
            }
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                return Long.parseLong(element.getAsString().replace(",", "").trim());
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }
}
