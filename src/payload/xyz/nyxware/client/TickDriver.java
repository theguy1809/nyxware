package xyz.nyxware.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.util.MovementInput;
import xyz.nyxware.hook.Hooks;
import xyz.nyxware.module.combat.AutoBlockModule;
import xyz.nyxware.module.combat.KillAuraModule;
import xyz.nyxware.module.movement.FallbackMovementInput;
import xyz.nyxware.module.network.BacktrackModule;
import xyz.nyxware.util.RotationManager;

/**
 * Extra driver for Hooks.onUpdate().  The normal path is the Mixin into
 * EntityPlayerSP.onUpdate(), with PlayerTickEvent as a fallback.  Render
 * dispatcher runs for every frame in a world, so it calls Hooks.onUpdate()
 * once for a player tick that no other path has handled yet.  This keeps
 * KillAura, Sprint and the other pre-update modules active if the Mixin is
 * skipped and the tick event does not arrive.
 */
public final class TickDriver {
    private static int lastTick = Integer.MIN_VALUE;
    private static int lastExtraTick = Integer.MIN_VALUE;
    private static boolean infoLogged;
    private static boolean errorLogged;
    private static boolean fallbackRotated;
    private static EntityPlayerSP rotationPlayer;
    private static float savedYaw;
    private static float savedPitch;
    private static float savedPrevYaw;
    private static float savedPrevPitch;
    private static float savedYawHead;
    private static float savedPrevYawHead;
    private static boolean inputFallbackLogged;

    private TickDriver() {
    }

    /** Called at the start of Hooks.onUpdate(). */
    public static void mark() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc != null && mc.field_71439_g != null) {
            lastTick = mc.field_71439_g.field_70173_aa;
        }
    }

    /** Called at the start of RenderDispatcher.onRenderTick(). */
    public static void onRenderTick() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71441_e == null || mc.field_71439_g == null) {
            return;
        }
        // Put the camera rotation back before anything is rendered.
        restoreFallbackRotation();
        // Clutch has its own once-per-player-tick guard inside tick().
        try {
            Clutch.tick();
        } catch (Throwable t) {
            if (!errorLogged) {
                errorLogged = true;
                System.err.println("[NyxwareNative] clutch tick failed:");
                t.printStackTrace(System.err);
            }
        }
        int tick = mc.field_71439_g.field_70173_aa;
        if (tick != lastTick) {
            if (!infoLogged) {
                infoLogged = true;
                System.out.println("[NyxwareNative] pre-update hook driven from render tick");
            }
            try {
                Hooks.onUpdate();
            } catch (Throwable t) {
                if (!errorLogged) {
                    errorLogged = true;
                    System.err.println("[NyxwareNative] render tick pre-update failed:");
                    t.printStackTrace(System.err);
                }
            }
        }
        tickExtras(tick);
    }

    /**
     * Called right after Hooks.onUpdate() in the player-tick fallback.  When
     * the EntityPlayerSP Mixin is missing, the walking hook never runs, so
     * hold the silent aim rotation on the player for this tick.  The vanilla
     * walking packet then sends the aim rotation together with the movement,
     * and fixMovementInput() rotates the movement input to match it.
     */
    public static void applyFallbackRotation() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null) {
            return;
        }
        // A previous tick may still be held if two ticks ran in one frame.
        restoreFallbackRotation();
        if (KillAuraModule.walkingHookPresent() || !RotationManager.rotating) {
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        rotationPlayer = player;
        savedYaw = player.field_70177_z;
        savedPitch = player.field_70125_A;
        savedPrevYaw = player.field_70126_B;
        savedPrevPitch = player.field_70127_C;
        savedYawHead = player.field_70761_aq;
        savedPrevYawHead = player.field_70760_ar;
        player.field_70177_z = RotationManager.serverYaw;
        player.field_70125_A = RotationManager.serverPitch;
        fallbackRotated = true;
    }

    /** Puts the camera rotation back after the held fallback tick. */
    public static void restoreFallbackRotation() {
        if (!fallbackRotated) {
            return;
        }
        fallbackRotated = false;
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null || mc.field_71439_g != rotationPlayer) {
            rotationPlayer = null;
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        player.field_70177_z = savedYaw;
        player.field_70125_A = savedPitch;
        player.field_70126_B = savedPrevYaw;
        player.field_70127_C = savedPrevPitch;
        player.field_70761_aq = savedYawHead;
        player.field_70760_ar = savedPrevYawHead;
        rotationPlayer = null;
        // The normal walking packet just sent serverYaw/serverPitch.  Keep the
        // same rotation bookkeeping as the walking hook so smoothing and the
        // return rotation start from the real aim.
        RotationManager.setLast(RotationManager.serverYaw, RotationManager.serverPitch,
                RotationManager.lastPitch);
    }

    /**
     * Movement fix for the fallback silent rotation.  The player rotation is
     * held at the aim for this tick, so rotate the movement input by the
     * difference between the camera yaw and the sent aim yaw.  The world
     * movement direction stays the same, and the input matches the look.
     */
    public static void fixMovementInput(MovementInput input) {
        if (!fallbackRotated || input == null || !RotationManager.movementFix()) {
            return;
        }
        float forward = input.field_78900_b;
        float strafe = input.field_78902_a;
        if (forward == 0.0f && strafe == 0.0f) {
            return;
        }
        double delta = Math.toRadians(savedYaw - RotationManager.serverYaw);
        float cos = (float) Math.cos(delta);
        float sin = (float) Math.sin(delta);
        input.field_78900_b = strafe * sin + forward * cos;
        input.field_78902_a = strafe * cos - forward * sin;
    }

    /**
     * Replaces the player's movement input with a small wrapper that applies
     * the move fix right after updatePlayerMoveState(), when the walking
     * hook's MixinMovementInputFromOptions would normally run.  Used only
     * when the player Mixin is missing.
     */
    public static void installFallbackMovementInput() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null || mc.field_71474_y == null) {
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        if (player.field_71158_b instanceof FallbackMovementInput) {
            return;
        }
        player.field_71158_b = new FallbackMovementInput(mc.field_71474_y);
        if (!inputFallbackLogged) {
            inputFallbackLogged = true;
            System.out.println("[NyxwareNative] fallback movement input active");
        }
    }

    /**
     * AutoBlock and Backtrack are not driven by any hook that is present in
     * every injection setup, so run them once per player tick from here.
     * Hooks.onUpdate() marks lastTick when the player Mixin or the player tick
     * fallback already ran it, but these two still need their own tick.
     */
    private static void tickExtras(int tick) {
        if (tick == lastExtraTick) {
            return;
        }
        lastExtraTick = tick;
        try {
            // Attack after the walking packet, before AutoBlock can press the
            // use key again for the next tick.
            KillAuraModule.tickPostMotionFallback();
            AutoBlockModule.tickDriver();
            BacktrackModule.tickDriver();
        } catch (Throwable t) {
            if (!errorLogged) {
                errorLogged = true;
                System.err.println("[NyxwareNative] tick driver update failed:");
                t.printStackTrace(System.err);
            }
        }
    }
}
