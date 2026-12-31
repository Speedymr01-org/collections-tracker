package dev.speedymr.collectionstracker.forge;

import dev.speedymr.collectionstracker.CollectionTrackerClient;
import dev.speedymr.collectionstracker.CollectionsTracker;
import dev.speedymr.collectionstracker.ui.HudRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraftforge.client.event.AddGuiOverlayLayersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.SystemMessageReceivedEvent;
import net.minecraftforge.client.gui.overlay.ForgeLayeredDraw;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.function.Consumer;

@Mod(CollectionsTracker.MOD_ID)
public final class CollectionsTrackerForge {
    private static final Identifier HUD_LAYER = Identifier.fromNamespaceAndPath(CollectionsTracker.MOD_ID, "hud");

    public CollectionsTrackerForge() {
        CollectionsTracker.bootstrap();
        RegisterKeyMappingsEvent.BUS.addListener(event -> event.register(CollectionTrackerClient.OPEN_KEY));
        TickEvent.ClientTickEvent.Post.BUS.addListener(event -> {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft != null) {
                CollectionTrackerClient.get().tick(minecraft);
            }
        });
        AddGuiOverlayLayersEvent.BUS.addListener(event ->
                event.getLayeredDraw().addAbove(ForgeLayeredDraw.CHAT_OVERLAY, HUD_LAYER, HudRenderer::extract));
        // CancellableEventBus overloads addListener(Consumer) and addListener(Predicate), so the lambda needs an explicit target type.
        SystemMessageReceivedEvent.BUS.addListener((Consumer<SystemMessageReceivedEvent>) event ->
                CollectionTrackerClient.get().onGameMessage(event.getMessage(), event.isOverlay()));
        ScreenEvent.Init.Post.BUS.addListener(event ->
                CollectionTrackerClient.get().onScreenOpen(event.getScreen()));
    }
}
