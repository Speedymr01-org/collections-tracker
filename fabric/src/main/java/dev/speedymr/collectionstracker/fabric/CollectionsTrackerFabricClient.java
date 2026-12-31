package dev.speedymr.collectionstracker.fabric;

import dev.speedymr.collectionstracker.CollectionTrackerClient;
import dev.speedymr.collectionstracker.CollectionsTracker;
import dev.speedymr.collectionstracker.ui.HudRenderer;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.resources.Identifier;

public final class CollectionsTrackerFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        CollectionsTracker.bootstrap();
        KeyMappingHelper.registerKeyMapping(CollectionTrackerClient.OPEN_KEY);
        ClientTickEvents.END_CLIENT_TICK.register(CollectionTrackerClient.get()::tick);
        ClientReceiveMessageEvents.GAME.register((message, overlay) ->
                CollectionTrackerClient.get().onGameMessage(message, overlay));
        ScreenEvents.AFTER_INIT.register((minecraft, screen, scaledWidth, scaledHeight) ->
                CollectionTrackerClient.get().onScreenOpen(screen));
        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(CollectionsTracker.MOD_ID, "hud"),
                HudRenderer::extract
        );
    }
}
