package dev.speedymr.collectionstracker.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.speedymr.collectionstracker.CollectionsTracker;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Handles Mojang key-pair authentication against the hysky.de proxy.
 *
 * <p>All Minecraft API calls run on the MC client thread (via
 * {@link net.minecraft.client.multiplayer.ProfileKeyPairManager#prepareKeyPair()}); the HTTP
 * call and token write run on the daemon scheduler thread. The {@code token} field is
 * {@code volatile} so that reads from the client thread are always visible.
 *
 * <p>{@link #getToken()} returns the current bearer token, or {@code null} if none has been
 * obtained yet (offline mode, key expired, authentication failed, or not yet completed).
 */
public final class ApiAuthentication {

    private static final String AUTH_URL = "https://hysky.de/api/aaron/authenticate";
    private static final String MOD_ID = "collectionstracker";
    private static final String MOD_VERSION = "0.0.2";
    private static final long RETRY_DELAY_SECONDS = 5L * 60L;

    private static volatile String token = null;

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "collectionstracker-auth");
        thread.setDaemon(true);
        return thread;
    });

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final SecureRandom RANDOM = new SecureRandom();

    private static volatile boolean initCalled = false;

    private ApiAuthentication() {
    }

    /**
     * Idempotent — safe to call from {@code ensureInitialized()}. Spawns an async task that
     * fetches the player's Mojang key pair and authenticates against the hysky.de proxy.
     */
    public static void init() {
        if (initCalled) {
            return;
        }
        initCalled = true;
        SCHEDULER.submit(ApiAuthentication::authenticate);
    }

    /**
     * Returns the current bearer token, or {@code null} if authentication has not yet completed
     * or failed.
     */
    public static String getToken() {
        return token;
    }

    // ------------------------------------------------------------------
    // Internal auth flow
    // ------------------------------------------------------------------

    private static void authenticate() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.getProfileKeyPairManager().prepareKeyPair().thenAcceptAsync(optional -> {
                if (optional.isEmpty()) {
                    CollectionsTracker.LOGGER.warn("[CollectionsTracker] No Mojang key pair available (offline mode?)");
                    scheduleRetry();
                    return;
                }
                var keyPair = optional.get();

                try {
                    var publicKeyData = keyPair.publicKey().data();

                    if (publicKeyData.hasExpired()) {
                        CollectionsTracker.LOGGER.warn("[CollectionsTracker] Mojang public key has expired; skipping proxy auth");
                        scheduleRetry();
                        return;
                    }

                    // Player UUID (no dashes)
                    String playerUuid = "";
                    if (minecraft.getUser() != null && minecraft.getUser().getProfileId() != null) {
                        playerUuid = minecraft.getUser().getProfileId().toString().replace("-", "").toLowerCase(Locale.ROOT);
                    }

                    // Public key bytes
                    byte[] publicKeyBytes = publicKeyData.key().getEncoded();
                    String publicKeyB64 = Base64.getMimeEncoder().encodeToString(publicKeyBytes);

                    // Public key signature
                    byte[] sigBytes = publicKeyData.keySignature();
                    String sigB64 = Base64.getEncoder().encodeToString(sigBytes);

                    // Key expiry
                    Instant expiresAtInstant = publicKeyData.expiresAt();
                    long expiresAtMillis = expiresAtInstant.toEpochMilli();

                    // Random challenge bytes
                    byte[] randomBytes = new byte[16];
                    RANDOM.nextBytes(randomBytes);
                    String originalB64 = Base64.getEncoder().encodeToString(randomBytes);

                    // Sign the random bytes with the private key
                    Signature signer = Signature.getInstance("SHA256withRSA");
                    signer.initSign(keyPair.privateKey());
                    signer.update(randomBytes);
                    byte[] signedBytes = signer.sign();
                    String signedB64 = Base64.getEncoder().encodeToString(signedBytes);

                    // Build JSON payload
                    JsonObject keyPairObj = new JsonObject();
                    keyPairObj.addProperty("uuid", playerUuid);
                    keyPairObj.addProperty("publicKey", publicKeyB64);
                    keyPairObj.addProperty("publicKeySignature", sigB64);
                    keyPairObj.addProperty("expiresAt", expiresAtMillis);

                    JsonObject signedDataObj = new JsonObject();
                    signedDataObj.addProperty("original", originalB64);
                    signedDataObj.addProperty("signed", signedB64);

                    JsonObject payload = new JsonObject();
                    payload.add("keyPair", keyPairObj);
                    payload.add("signedData", signedDataObj);
                    payload.addProperty("mod", MOD_ID);
                    payload.addProperty("minecraftVersion", SharedConstants.getCurrentVersion().name());
                    payload.addProperty("modVersion", MOD_VERSION);

                    String body = payload.toString();

                    HttpRequest request = HttpRequest.newBuilder(URI.create(AUTH_URL))
                            .timeout(Duration.ofSeconds(20))
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                            .build();

                    HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                            .thenAcceptAsync(ApiAuthentication::handleAuthResponse, SCHEDULER);

                } catch (Exception exception) {
                    CollectionsTracker.LOGGER.warn("[CollectionsTracker] Failed to build Mojang auth payload", exception);
                    scheduleRetry();
                }
            }, SCHEDULER);
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Failed to start Mojang auth", exception);
            scheduleRetry();
        }
    }

    private static void handleAuthResponse(HttpResponse<String> response) {
        try {
            int status = response.statusCode();
            String body = response.body() == null ? "" : response.body();
            if (status < 200 || status >= 300) {
                CollectionsTracker.LOGGER.warn("[CollectionsTracker] Mojang auth failed (HTTP {}): {}", status, body);
                scheduleRetry();
                return;
            }
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            String newToken = root.get("token").getAsString();
            long issuedAt = root.get("issuedAt").getAsLong();
            long expiresAt = root.get("expiresAt").getAsLong();

            token = newToken;
            CollectionsTracker.LOGGER.info("[CollectionsTracker] Mojang proxy auth succeeded");

            // Schedule refresh 5 minutes before expiry
            long lifetimeMs = expiresAt - issuedAt;
            long delayMs = lifetimeMs - (5L * 60L * 1000L);
            if (delayMs < 60_000L) {
                delayMs = 60_000L;
            }
            SCHEDULER.schedule(ApiAuthentication::refresh, delayMs, TimeUnit.MILLISECONDS);
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Failed to parse Mojang auth response", exception);
            scheduleRetry();
        }
    }

    private static void refresh() {
        // Reset initCalled so authenticate() can run again
        initCalled = false;
        authenticate();
    }

    private static void scheduleRetry() {
        SCHEDULER.schedule(() -> {
            initCalled = false;
            authenticate();
        }, RETRY_DELAY_SECONDS, TimeUnit.SECONDS);
    }
}
