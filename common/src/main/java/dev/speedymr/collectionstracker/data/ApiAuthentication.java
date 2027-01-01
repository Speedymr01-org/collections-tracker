package dev.speedymr.collectionstracker.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.speedymr.collectionstracker.CollectionsTracker;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.world.entity.player.ProfileKeyPair;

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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Handles Mojang key-pair authentication against the hysky.de proxy.
 *
 * <p>Minecraft key-pair access ({@link ProfileKeyPairManager#prepareKeyPair()}) and reading the
 * player's UUID always happen on the client thread. Payload signing, the HTTP exchange, token
 * state and retry/refresh scheduling run on a single daemon scheduler thread. {@code token} and
 * {@code tokenExpiresAtMs} are {@code volatile} so the client thread always sees the latest values.
 *
 * <p>{@link #getToken()} returns the current bearer token, or {@code null} if none is available
 * (offline mode, key expired, authentication failed, not yet completed, or invalidated).
 */
public final class ApiAuthentication {

    private static final String AUTH_URL = "https://api.azureaaron.net/authenticate";
    /**
     * The auth endpoint only accepts requests that identify as a known allowed mod. Other mods
     * (e.g. Waypointer) authenticate by sending Skyblocker's mod id and User-Agent prefix, so we
     * do the same; the report version is our own.
     */
    private static final String MOD_ID = "skyblocker";
    /** Reported to the auth endpoint; keep in sync with {@code mod_version} in gradle.properties. */
    private static final String MOD_VERSION = "0.1.0";
    private static final long RETRY_DELAY_MS = 60L * 1000L;
    private static final long MIN_REAUTH_INTERVAL_MS = 30_000L;

    private static volatile String token = null;
    private static volatile long tokenExpiresAtMs = 0L;
    private static volatile boolean initCalled = false;
    private static volatile long lastAuthAttemptAt = 0L;
    private static final AtomicBoolean authInFlight = new AtomicBoolean(false);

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

    private ApiAuthentication() {
    }

    /** User-Agent sent with auth requests; mirrors the Skyblocker-style identifier accepted by the auth service. */
    private static String userAgent() {
        return "Skyblocker/" + MOD_VERSION + " (" + SharedConstants.getCurrentVersion().name() + ")";
    }

    /**
     * Idempotent — safe to call from {@code ensureInitialized()}. Starts the asynchronous Mojang
     * key-pair authentication flow.
     */
    public static void init() {
        if (initCalled) {
            return;
        }
        initCalled = true;
        scheduleAuthOnClientThread(0L);
    }

    /**
     * Returns the current bearer token, or {@code null} if authentication has not completed, failed,
     * was invalidated, or the token has expired. An expired token triggers a re-authentication.
     */
    public static String getToken() {
        String current = token;
        if (current == null) {
            return null;
        }
        if (tokenExpiresAtMs > 0L && tokenExpiresAtMs <= System.currentTimeMillis()) {
            invalidate();
            return null;
        }
        return current;
    }

    /**
     * Discards the current token (for example after the proxy rejected it with HTTP 401/403) and
     * schedules a fresh authentication. Safe to call from any thread.
     */
    public static void invalidate() {
        token = null;
        tokenExpiresAtMs = 0L;
        scheduleAuthOnClientThread(0L);
    }

    // ------------------------------------------------------------------
    // Internal auth flow
    // ------------------------------------------------------------------

    /** Runs {@link #beginAuth()} on the client thread after an optional delay. */
    private static void scheduleAuthOnClientThread(long delayMs) {
        Runnable submit = () -> {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft != null) {
                minecraft.execute(ApiAuthentication::beginAuth);
            }
        };
        if (delayMs <= 0L) {
            SCHEDULER.submit(submit);
        } else {
            SCHEDULER.schedule(submit, delayMs, TimeUnit.MILLISECONDS);
        }
    }

    /** Client-thread entry point: grabs the key-pair manager and starts the key-pair request. */
    private static void beginAuth() {
        if (!authInFlight.compareAndSet(false, true)) {
            return;
        }
        long now = System.currentTimeMillis();
        long wait = lastAuthAttemptAt + MIN_REAUTH_INTERVAL_MS - now;
        if (wait > 0L) {
            authInFlight.set(false);
            scheduleAuthOnClientThread(wait);
            return;
        }
        lastAuthAttemptAt = now;

        Minecraft minecraft = Minecraft.getInstance();
        UUID playerId = minecraft.getUser() == null ? null : minecraft.getUser().getProfileId();
        if (playerId == null) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Player UUID is unavailable; skipping Mojang proxy auth");
            scheduleRetry();
            return;
        }
        ProfileKeyPairManager keyPairManager = minecraft.getProfileKeyPairManager();
        if (keyPairManager == null) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Mojang profile key manager is unavailable");
            scheduleRetry();
            return;
        }
        try {
            keyPairManager.prepareKeyPair().whenCompleteAsync(
                    (optional, throwable) -> handleKeyPair(playerId, optional, throwable),
                    SCHEDULER);
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Failed to start Mojang key-pair fetch", exception);
            scheduleRetry();
        }
    }

    private static void handleKeyPair(UUID playerId, Optional<ProfileKeyPair> optional, Throwable throwable) {
        if (throwable != null) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Failed to fetch Mojang key pair", throwable);
            scheduleRetry();
            return;
        }
        if (optional == null || optional.isEmpty()) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] No Mojang key pair available (offline mode?)");
            scheduleRetry();
            return;
        }
        try {
            ProfileKeyPair keyPair = optional.get();
            var publicKeyData = keyPair.publicKey().data();

            if (publicKeyData.hasExpired()) {
                CollectionsTracker.LOGGER.warn("[CollectionsTracker] Mojang public key has expired; skipping proxy auth");
                scheduleRetry();
                return;
            }

            byte[] publicKeyBytes = publicKeyData.key().getEncoded();
            String publicKeyB64 = Base64.getEncoder().encodeToString(publicKeyBytes);
            String sigB64 = Base64.getEncoder().encodeToString(publicKeyData.keySignature());
            Instant expiresAtInstant = publicKeyData.expiresAt();
            long expiresAtMillis = expiresAtInstant.toEpochMilli();

            byte[] randomBytes = new byte[16];
            RANDOM.nextBytes(randomBytes);
            String originalB64 = Base64.getEncoder().encodeToString(randomBytes);

            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(keyPair.privateKey());
            signer.update(randomBytes);
            String signedB64 = Base64.getEncoder().encodeToString(signer.sign());

            // Follow the working Waypointer auth request exactly: dashed UUID, plain standard
            // Base64 for the public key and signatures, mod "skyblocker", Skyblocker User-Agent.
            JsonObject keyPairObj = new JsonObject();
            keyPairObj.addProperty("uuid", playerId.toString());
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

            HttpRequest request = HttpRequest.newBuilder(URI.create(AUTH_URL))
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", userAgent())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                    .build();

            HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                    .whenCompleteAsync((response, error) -> handleAuthResponse(response, error), SCHEDULER);
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Failed to build or send Mojang auth request", exception);
            scheduleRetry();
        }
    }

    private static void handleAuthResponse(HttpResponse<String> response, Throwable throwable) {
        if (throwable != null) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Mojang proxy auth request failed", throwable);
            scheduleRetry();
            return;
        }
        try {
            int status = response.statusCode();
            String body = response.body() == null ? "" : response.body();
            if (status < 200 || status >= 300) {
                String compact = body.replaceAll("\\s+", " ").trim();
                if (compact.length() > 300) {
                    compact = compact.substring(0, 300) + "...";
                }
                CollectionsTracker.LOGGER.warn("[CollectionsTracker] Mojang auth failed (HTTP {}): {}", status, compact);
                scheduleRetry();
                return;
            }
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            String newToken = root.get("token").getAsString();
            long issuedAt = root.get("issuedAt").getAsLong();
            long expiresAt = root.get("expiresAt").getAsLong();

            token = newToken;
            tokenExpiresAtMs = expiresAt;
            authInFlight.set(false);
            CollectionsTracker.LOGGER.info("[CollectionsTracker] Mojang proxy auth succeeded");

            // Refresh 5 minutes before expiry (at least one minute from now).
            long lifetimeMs = Math.max(0L, expiresAt - issuedAt);
            long delayMs = lifetimeMs - (5L * 60L * 1000L);
            if (delayMs < 60_000L) {
                delayMs = 60_000L;
            }
            scheduleAuthOnClientThread(delayMs);
        } catch (Exception exception) {
            CollectionsTracker.LOGGER.warn("[CollectionsTracker] Failed to parse Mojang auth response", exception);
            scheduleRetry();
        }
    }

    private static void scheduleRetry() {
        authInFlight.set(false);
        scheduleAuthOnClientThread(RETRY_DELAY_MS);
    }
}
