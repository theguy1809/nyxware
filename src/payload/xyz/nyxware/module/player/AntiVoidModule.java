package xyz.nyxware.module.player;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.network.INetHandler;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.server.S07PacketRespawn;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S40PacketDisconnect;
import net.minecraft.util.BlockPos;
import net.minecraft.world.World;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.PacketQueue;
import xyz.nyxware.util.PacketUtils;
import xyz.nyxware.util.PlayerUtils;

/**
 * AntiVoid, upgraded.
 *
 * Mode 0 (Vanilla): when the player falls past the Distance limit over the
 * void, the downward motion is clamped at the next block layer, so the player
 * hovers there instead of falling into the void.
 * Mode 1 (NCP): the same clamp, plus one ground position packet per tick so
 * the server accepts the hover.
 * Mode 2 (Blink): outgoing packets are held with PacketQueue while the player
 * is over the void. When the fall reaches the Distance limit, the player is
 * moved back to the last safe ground position, a ground position packet is
 * sent and the held packets are released.
 *
 * The void check scans the whole block column below the player, so high
 * ground and liquid below are not treated as void.
 */
public class AntiVoidModule extends Module {
    private static final int MODE_VANILLA = 0;
    private static final int MODE_NCP = 1;
    private static final int MODE_BLINK = 2;

    public static SliderSetting mode;
    public static SliderSetting distance;
    public static ButtonSetting stopInWater;
    public static ButtonSetting safeCheck;

    private boolean blinking;
    private boolean queueOpen;
    private boolean hasSafe;
    private double safeX;
    private double safeY;
    private double safeZ;
    private World lastWorld;

    public AntiVoidModule(int key) {
        super("AntiVoid", Category.player, key);
    }

    @Override
    public void link() {
        mode = (SliderSetting) ModuleManager.setting(this, "Mode");
        distance = (SliderSetting) ModuleManager.setting(this, "Distance");
        stopInWater = (ButtonSetting) ModuleManager.setting(this, "Stop in water");
        safeCheck = (ButtonSetting) ModuleManager.setting(this, "Safe check");
    }

    private static int modeIndex() {
        return mode == null ? MODE_VANILLA : (int) Math.round(mode.getInput());
    }

    private static double distanceValue() {
        return distance == null ? 3.0 : Math.max(0.5, distance.getInput());
    }

    private static boolean inWater(EntityPlayerSP player) {
        return player.func_70090_H() || player.func_180799_ab();
    }

    @Override
    public void onEnable() {
        resetState();
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71441_e == null || mc.field_71439_g == null) {
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        if (player.field_70122_E && !inWater(player) && !overVoid(mc, player)) {
            storeSafe(player);
        }
    }

    @Override
    public String getInfo() {
        return mode == null ? "Vanilla" : mode.getDisplay(false);
    }

    private void resetState() {
        stopBlink();
        blinking = false;
        hasSafe = false;
        safeX = 0.0;
        safeY = 0.0;
        safeZ = 0.0;
    }

    @Override
    public void onDisable() {
        resetState();
        lastWorld = null;
    }

    /**
     * A server teleport, respawn or disconnect move the server side player, so
     * the old safe spot is no longer valid. Release the held packets first.
     */
    @Override
    public boolean onReceivePacket(Packet packet, INetHandler handler) {
        if (packet instanceof S08PacketPlayerPosLook || packet instanceof S07PacketRespawn
                || packet instanceof S40PacketDisconnect) {
            stopBlink();
            blinking = false;
            hasSafe = false;
        }
        return true;
    }

    private void stopBlink() {
        blinking = false;
        if (queueOpen) {
            queueOpen = false;
            PacketQueue.close();
        }
    }

    @Override
    public void onUpdate() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71441_e == null || mc.field_71439_g == null) {
            stopBlink();
            blinking = false;
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        if (mc.field_71441_e != lastWorld) {
            // New world or dimension: drop the old safe spot and held packets.
            lastWorld = mc.field_71441_e;
            stopBlink();
            hasSafe = false;
            safeX = 0.0;
            safeY = 0.0;
            safeZ = 0.0;
        }
        if (player.field_70173_aa <= 50) {
            resetState();
            return;
        }
        if (player.field_71075_bZ.field_75101_c) {
            return;
        }
        boolean water = inWater(player);
        if (water && (stopInWater == null || stopInWater.isToggled())) {
            stopBlink();
            if (player.field_70122_E) {
                storeSafe(player);
            }
            return;
        }
        boolean over = overVoid(mc, player);
        if (player.field_70122_E) {
            stopBlink();
            if (!over) {
                storeSafe(player);
            }
            return;
        }
        if (modeIndex() == MODE_BLINK) {
            blinkUpdate(mc, player, over);
            return;
        }
        stopBlink();
        if (!over || player.field_70143_R <= distanceValue()) {
            return;
        }
        clampMotion(player);
        if (modeIndex() == MODE_NCP) {
            PacketUtils.sendNoEvent(new C03PacketPlayer.C04PacketPlayerPosition(
                    player.field_70165_t, player.field_70163_u, player.field_70161_v, true));
        }
    }

    /**
     * Clamps the downward motion at the next block layer, so the player stops
     * at that layer instead of falling through it.
     */
    private static void clampMotion(EntityPlayerSP player) {
        double floorY = Math.floor(player.field_70163_u);
        if (player.field_70181_x < 0.0
                && player.field_70163_u + player.field_70181_x < floorY) {
            player.field_70181_x = floorY - player.field_70163_u;
            if (player.field_70181_x == 0.0) {
                player.field_70122_E = true;
            }
            player.field_70143_R = 0.0f;
        }
    }

    private void blinkUpdate(Minecraft mc, EntityPlayerSP player, boolean over) {
        if (!blinking) {
            if (!over || !hasSafe) {
                return;
            }
            if (!safeSpotValid()) {
                hasSafe = false;
                return;
            }
            blinking = true;
            if (!queueOpen) {
                queueOpen = true;
                PacketQueue.open();
            }
            return;
        }
        if (!over) {
            stopBlink();
            return;
        }
        if (!safeSpotValid()) {
            stopBlink();
            hasSafe = false;
            return;
        }
        if (player.field_70143_R > distanceValue()) {
            teleportBack(player);
        }
    }

    private boolean safeSpotValid() {
        if (safeCheck != null && !safeCheck.isToggled()) {
            return true;
        }
        return PlayerUtils.heightAboveGround(safeX, safeY, safeZ) >= 0.0;
    }

    private void teleportBack(EntityPlayerSP player) {
        double x = safeX;
        double y = safeY;
        double z = safeZ;
        // Release the held falling packets first, then send the recovery.
        stopBlink();
        player.func_70107_b(x, y, z);
        player.field_70159_w = 0.0;
        player.field_70181_x = 0.0;
        player.field_70179_y = 0.0;
        player.field_70143_R = 0.0f;
        PacketUtils.sendNoEvent(new C03PacketPlayer.C04PacketPlayerPosition(x, y, z, true));
    }

    private void storeSafe(EntityPlayerSP player) {
        safeX = player.field_70165_t;
        safeY = player.field_70163_u;
        safeZ = player.field_70161_v;
        hasSafe = true;
    }

    /**
     * True when the block column below the player has no solid block and no
     * liquid down to the bottom of the world.
     */
    private static boolean overVoid(Minecraft mc, EntityPlayerSP player) {
        if (mc == null || mc.field_71441_e == null || player == null) {
            return false;
        }
        int x = (int) Math.floor(player.field_70165_t);
        int z = (int) Math.floor(player.field_70161_v);
        int top = Math.min(255, (int) Math.floor(player.field_70163_u) - 1);
        for (int y = top; y >= 0; --y) {
            IBlockState state = mc.field_71441_e.func_180495_p(new BlockPos(x, y, z));
            if (state == null) {
                continue;
            }
            Block block = state.func_177230_c();
            if (block == null) {
                continue;
            }
            Material material = block.func_149688_o();
            if (material == null) {
                continue;
            }
            if (material.func_76220_a() || material.func_76224_d()) {
                return false;
            }
        }
        return true;
    }
}
