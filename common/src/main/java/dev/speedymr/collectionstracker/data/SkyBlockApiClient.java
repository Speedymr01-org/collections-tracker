package dev.speedymr.collectionstracker.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Small asynchronous client for the public Hypixel API v2 endpoints used by this mod. */
public final class SkyBlockApiClient {
    public static final String CATALOG_URL = "https://api.hypixel.net/v2/resources/skyblock/collections";
    public static final String PROFILES_URL = "https://api.hypixel.net/v2/skyblock/profiles?uuid=";
    private static final String PROXY_BASE = "https://hysky.de/api/hypixel/v2/";
    private static final String USER_AGENT = "CollectionsTracker/1.0.0 (+https://github.com/Speedymr01-org/collections-tracker)";

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private SkyBlockApiClient() {
    }

    public record Result<T>(T value, String error) {
        public boolean ok() {
            return error == null && value != null;
        }

        public static <T> Result<T> success(T value) {
            return new Result<>(value, null);
        }

        public static <T> Result<T> failure(String error) {
            return new Result<>(null, error);
        }
    }

    public static CompletableFuture<Result<CollectionCatalog>> fetchCatalog() {
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(CATALOG_URL))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
        } catch (Exception exception) {
            return CompletableFuture.completedFuture(Result.failure("Could not build catalogue request: " + exception.getMessage()));
        }
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle((response, throwable) -> {
                    if (throwable != null) {
                        return Result.<CollectionCatalog>failure(networkError(throwable, false));
                    }
                    try {
                        if (response.statusCode() < 200 || response.statusCode() >= 300) {
                            return Result.failure("Catalogue request failed (HTTP " + response.statusCode() + ").");
                        }
                        JsonElement element = JsonParser.parseString(response.body());
                        if (!element.isJsonObject()) {
                            return Result.failure("Catalogue response was not a JSON object.");
                        }
                        JsonObject root = element.getAsJsonObject();
                        if (root.has("success") && root.get("success").isJsonPrimitive() && !root.get("success").getAsBoolean()) {
                            return Result.failure(errorCause(root, "Hypixel returned an unsuccessful catalogue response."));
                        }
                        CollectionCatalog catalog = CollectionCatalog.parse(root);
                        if (catalog.isEmpty()) {
                            return Result.failure("Catalogue response did not contain any collections.");
                        }
                        return Result.success(catalog);
                    } catch (Exception exception) {
                        return Result.failure("Could not parse catalogue: " + exception.getMessage());
                    }
                });
    }

    public static CompletableFuture<Result<SkyBlockProfiles>> fetchProfiles(UUID playerId, String apiKey) {
        if (playerId == null) {
            return CompletableFuture.completedFuture(Result.failure("Player UUID is not available yet."));
        }
        final boolean viaProxy;
        HttpRequest request;
        try {
            String encoded = URLEncoder.encode(playerId.toString().replace("-", ""), StandardCharsets.UTF_8);
            String token = apiKey != null && !apiKey.isBlank() ? null : ApiAuthentication.getToken();
            if (token != null) {
                viaProxy = true;
                request = HttpRequest.newBuilder(URI.create(PROXY_BASE + "skyblock/profiles?uuid=" + encoded))
                        .timeout(Duration.ofSeconds(20))
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "application/json")
                        .header("Hysky-Authorization", "Bearer " + token)
                        .GET()
                        .build();
            } else if (apiKey != null && !apiKey.isBlank()) {
                viaProxy = false;
                request = HttpRequest.newBuilder(URI.create(PROFILES_URL + encoded))
                        .timeout(Duration.ofSeconds(20))
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "application/json")
                        .header("API-Key", apiKey.trim())
                        .GET()
                        .build();
            } else {
                return CompletableFuture.completedFuture(Result.failure("Authenticating via Mojang proxy... (or add an API key)"));
            }
        } catch (Exception exception) {
            return CompletableFuture.completedFuture(Result.failure("Could not build profile request: " + exception.getMessage()));
        }
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .handle((response, throwable) -> {
                    if (throwable != null) {
                        return Result.<SkyBlockProfiles>failure(networkError(throwable, viaProxy));
                    }
                    int status = response.statusCode();
                    String body = response.body() == null ? "" : response.body();
                    JsonObject root = null;
                    try {
                        JsonElement element = JsonParser.parseString(body);
                        if (element.isJsonObject()) {
                            root = element.getAsJsonObject();
                        }
                    } catch (Exception ignored) {
                        // Non-JSON error pages are handled below.
                    }
                    if (status == 403 || status == 401) {
                        String cause = root == null ? "" : errorCause(root, "");
                        if (viaProxy) {
                            ApiAuthentication.invalidate();
                            return Result.failure(cause.isBlank()
                                    ? "Proxy session rejected (HTTP " + status + "). Re-authenticating..."
                                    : cause + " (HTTP " + status + "); re-authenticating...");
                        }
                        return Result.failure(cause.isBlank()
                                ? "Hypixel rejected the API key (HTTP " + status + ")."
                                : cause + " (HTTP " + status + ")");
                    }
                    if (status == 429) {
                        return Result.failure((viaProxy ? "Proxy" : "Hypixel") + " rate limit reached. Retrying shortly.");
                    }
                    if (status < 200 || status >= 300) {
                        String cause = root == null ? "" : errorCause(root, "");
                        if (cause.isBlank()) {
                            String trimmed = body.replaceAll("\\s+", " ").trim();
                            cause = trimmed.length() > 120 ? trimmed.substring(0, 120) + "..." : trimmed;
                        }
                        return Result.failure("Profile request failed (HTTP " + status + ")" + (cause.isBlank() ? "." : ": " + cause));
                    }
                    if (root == null) {
                        return Result.failure("Hypixel returned an unexpected non-JSON response.");
                    }
                    try {
                        if (root.has("success") && root.get("success").isJsonPrimitive() && !root.get("success").getAsBoolean()) {
                            return Result.failure(errorCause(root, "Hypixel returned an unsuccessful profile response."));
                        }
                        SkyBlockProfiles profiles = SkyBlockProfiles.parse(root);
                        return Result.success(profiles);
                    } catch (Exception exception) {
                        return Result.failure("Could not parse profiles: " + exception.getMessage());
                    }
                });
    }

    private static String networkError(Throwable throwable, boolean viaProxy) {
        Throwable cause = throwable;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String name = cause.getClass().getSimpleName();
        String message = cause.getMessage();
        String destination = viaProxy ? "proxy" : "Hypixel";
        if (name.contains("Timeout")) {
            return "Request to " + destination + " timed out. Retrying shortly.";
        }
        return "Network error (" + name + ")" + (message == null || message.isBlank() ? "." : ": " + message);
    }

    private static String errorCause(JsonObject root, String fallback) {
        String cause = "";
        JsonElement element = root.get("cause");
        if (element != null && element.isJsonPrimitive()) {
            try {
                cause = element.getAsString();
            } catch (Exception ignored) {
                cause = "";
            }
        }
        if (cause.isBlank()) {
            element = root.get("message");
            if (element != null && element.isJsonPrimitive()) {
                try {
                    cause = element.getAsString();
                } catch (Exception ignored) {
                    cause = "";
                }
            }
        }
        return cause.isBlank() ? fallback : cause;
    }
}
