package dev.speedymr.collectionstracker.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Minecraft 26.3 implementations of the small API surface that changed in 26.2/26.3.
 * 26.3 replaced GLFW input with keyboard scancode constants, so KeyMappings use
 * {@link InputConstants.Type#KEYBOARD}.
 */
public final class McCompat {
    private McCompat() {
    }

    public static InputConstants.Type keyboardType() {
        return InputConstants.Type.KEYBOARD;
    }

    public static Screen screen(Minecraft minecraft) {
        return minecraft.gui.screen();
    }

    public static void setScreen(Minecraft minecraft, Screen screen) {
        minecraft.gui.setScreen(screen);
    }

    public static boolean isHudHidden(Minecraft minecraft) {
        return minecraft.gui.hud.isHidden();
    }
}
