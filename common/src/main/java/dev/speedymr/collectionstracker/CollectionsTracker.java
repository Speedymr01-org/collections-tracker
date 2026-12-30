package dev.speedymr.collectionstracker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Shared, loader-independent entry point. */
public final class CollectionsTracker {
    public static final String MOD_ID = "collectionstracker";
    public static final String MOD_NAME = "Collections Tracker";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_NAME);

    private CollectionsTracker() {
    }

    public static void bootstrap() {
        LOGGER.info("Collections Tracker {} starting", MOD_NAME);
        CollectionTrackerClient.get().start();
    }
}
