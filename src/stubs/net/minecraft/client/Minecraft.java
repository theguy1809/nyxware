package net.minecraft.client;

import com.google.common.util.concurrent.ListenableFuture;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.WorldClient;

/**
 * Compile-time stub for the 1.8.9 MCP client class.  Members intentionally use
 * MCP names (not SRG names): tools/RemapToSrg.java rewrites them to
 * func_/field_ names using build/mc-srg.jar + MCP mappings.
 */
public class Minecraft {
    public static Minecraft getMinecraft() {
        return null;
    }

    public ListenableFuture<Object> addScheduledTask(Runnable runnable) {
        return null;
    }

    public void displayGuiScreen(GuiScreen screen) {
    }

    public GuiScreen currentScreen;
    public EntityPlayerSP thePlayer;
    public WorldClient theWorld;
}
