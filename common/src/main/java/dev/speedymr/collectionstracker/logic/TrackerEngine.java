package dev.speedymr.collectionstracker.logic;

import dev.speedymr.collectionstracker.data.CollectionCatalog.CollectionDef;
import dev.speedymr.collectionstracker.data.CollectionCatalog.Tier;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pure collection tracking maths: stores a rolling window of samples and derives
 * items/min, SkyBlock XP/min and the data needed by the HUD. Contains no Minecraft
 * or HTTP code so it is easy to reason about and test.
 */
public final class TrackerEngine {
    public record Sample(long timeMs, long amount) {
    }

    private static final int MAX_SAMPLES = 96;

    private final ArrayDeque<Sample> history = new ArrayDeque<>();
    private CollectionDef def;
    private String collectionId = "";
    private String profileKey = "";
    private boolean coop;
    private int rateWindowSeconds = 120;
    private long lastAmount = Long.MIN_VALUE;
    private double ratePerMinute;
    private double xpPerMinute;

    /**
     * Updates the tracker context. Changing collection, profile or mode clears history;
     * a fresh catalogue definition for the same collection keeps the existing samples.
     */
    public void configure(CollectionDef definition, String collectionId, String profileKey, boolean coop, int rateWindowSeconds) {
        CollectionDef oldDef = this.def;
        boolean keyChanged = !Objects.equals(this.collectionId, collectionId)
                || !Objects.equals(this.profileKey, profileKey)
                || this.coop != coop
                || (oldDef == null) != (definition == null);
        boolean windowChanged = this.rateWindowSeconds != rateWindowSeconds;
        this.def = definition;
        this.collectionId = collectionId == null ? "" : collectionId;
        this.profileKey = profileKey == null ? "" : profileKey;
        this.coop = coop;
        this.rateWindowSeconds = Math.max(30, Math.min(600, rateWindowSeconds));
        if (keyChanged) {
            resetState();
        } else if (windowChanged || oldDef != definition) {
            recompute();
        }
    }

    public void clear() {
        this.def = null;
        this.collectionId = "";
        this.profileKey = "";
        this.coop = false;
        resetState();
    }

    private void resetState() {
        history.clear();
        lastAmount = Long.MIN_VALUE;
        ratePerMinute = 0.0;
        xpPerMinute = 0.0;
    }

    /**
     * Records the latest observed amount. Repeated calls within a second are coalesced so
     * the history stays compact while still handling rapid changes (for example demo mode).
     */
    public void observe(long amount, long nowMs) {
        if (def == null) {
            return;
        }
        if (lastAmount != Long.MIN_VALUE && amount < lastAmount) {
            // A collection should only grow. A decrease means a profile reset/switch.
            history.clear();
        }
        Sample last = history.peekLast();
        if (last != null && nowMs < last.timeMs()) {
            nowMs = last.timeMs();
        }
        if (last != null && amount == last.amount() && nowMs - last.timeMs() < 1000L) {
            lastAmount = amount;
            recompute();
            return;
        }
        if (last != null && nowMs - last.timeMs() < 1000L) {
            // The value changed within the same second; replace the just-added sample.
            history.removeLast();
        }
        history.addLast(new Sample(nowMs, Math.max(0L, amount)));
        while (history.size() > MAX_SAMPLES) {
            history.removeFirst();
        }
        lastAmount = amount;
        recompute();
    }

    private void recompute() {
        if (history.isEmpty() || def == null) {
            ratePerMinute = 0.0;
            xpPerMinute = 0.0;
            return;
        }
        Sample latest = history.peekLast();
        long cutoff = latest.timeMs() - rateWindowSeconds * 1000L;
        Sample baseline = latest;
        for (Sample sample : history) {
            if (sample.timeMs() >= cutoff) {
                baseline = sample;
                break;
            }
        }
        double minutes = (latest.timeMs() - baseline.timeMs()) / 60000.0;
        if (minutes < 0.01) {
            ratePerMinute = 0.0;
            xpPerMinute = 0.0;
            return;
        }
        long amountDelta = latest.amount() - baseline.amount();
        ratePerMinute = amountDelta > 0L ? amountDelta / minutes : 0.0;
        long xpDelta = def.skyBlockXpAt(latest.amount()) - def.skyBlockXpAt(baseline.amount());
        xpPerMinute = xpDelta > 0L ? xpDelta / minutes : 0.0;
    }

    public CollectionDef definition() {
        return def;
    }

    public long amount() {
        Sample latest = history.peekLast();
        return latest == null ? 0L : latest.amount();
    }

    public boolean hasObservation() {
        return !history.isEmpty();
    }

    public double ratePerMinute() {
        return ratePerMinute;
    }

    public double xpPerMinute() {
        return xpPerMinute;
    }

    public List<Sample> history() {
        return new ArrayList<>(history);
    }

    public int rateWindowSeconds() {
        return rateWindowSeconds;
    }

    public String collectionId() {
        return collectionId;
    }

    public String profileKey() {
        return profileKey;
    }

    public boolean coop() {
        return coop;
    }

    /** Remaining amount until the next tier, or 0 when maxed. */
    public long remaining() {
        if (def == null) {
            return 0L;
        }
        Tier next = def.nextTier(amount());
        return next == null ? 0L : Math.max(0L, next.amountRequired() - amount());
    }

    /** Seconds until the next tier at the current rate, or -1 when unavailable/maxed. */
    public double etaSeconds() {
        if (def == null) {
            return -1.0;
        }
        Tier next = def.nextTier(amount());
        if (next == null || ratePerMinute <= 0.0001) {
            return -1.0;
        }
        long remaining = Math.max(0L, next.amountRequired() - amount());
        return remaining / (ratePerMinute / 60.0);
    }
}
