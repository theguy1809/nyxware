package xyz.nyxware.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Stack;
import java.util.Vector;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLadder;
import net.minecraft.block.BlockVine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import xyz.nyxware.client.clutch.BlockData;
import xyz.nyxware.client.clutch.ClutchLadderPlanner;
import xyz.nyxware.client.clutch.ClutchPlacementPathUtils;
import xyz.nyxware.client.clutch.ClutchPlacementSearchStrategy;
import xyz.nyxware.client.clutch.ClutchSearchPlanner;
import xyz.nyxware.client.clutch.ClutchSim;
import xyz.nyxware.client.clutch.PlacementTarget;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.Setting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.KeyUtils;
import xyz.nyxware.util.PlayerUtils;
import xyz.nyxware.util.RotationManager;
import xyz.nyxware.util.RotationUtils;

/**
 * Clutch module, ported from reference source (gg.reference.module.blatant.Clutch) and its
 * clutch package. It predicts the landing spot with a 1.8.9 falling simulation,
 * then builds a placement path from nearby blocks / a ladder rescue and places
 * the blocks while smoothly aiming at the support faces.
 *
 * The logic runs once per player tick from RenderDispatcher#onRenderTick. The
 * silent aim rotation is handed to the rotation manager through ClutchModule.
 */
public final class Clutch {
    // reference source setting names
    private static final String S_ON_VOID = "On void";
    private static final String S_ON_LETHAL = "On lethal fall";
    private static final String S_ON_BLOCKS = "On more than x blocks";
    private static final String S_BLOCKS = "Blocks";
    private static final String S_SPEED = "Speed";
    private static final String S_SILENT = "Silent aim";
    private static final String S_STAIRCASE = "Allow staircase up";
    private static final String S_FAIL_DELAY = "Fail delay";
    private static final String S_SHOW_COUNT = "Show block count";
    private static final String S_LIMIT = "Limit blocks";
    private static final String S_MAX = "Max blocks";
    private static final String S_RETURN_SLOT = "Return to last slot";
    private static final String S_RETURN_DELAY = "Return delay";
    private static final String S_RESET_ANGLE = "Reset angle";
    private static final String S_RESET_DELAY = "Reset angle delay";
    private static final String S_BLACKLIST = "Blacklist";
    private static final String S_HELD_WHITELIST = "Held whitelist";
    private static final String S_AUTO_LADDER = "Auto ladder";
    private static final String S_LEGIT = "Legit";

    private static final int[] PREFERRED_BLOCK_IDS = {
            35, 1, 5, 159, 179, 172, 121, 49, 89, 41, 42, 57, 133, 152, 20, 45, 98, 4, 3, 2,
            7, 13, 14, 15, 16, 73, 82, 87, 88, 110, 112, 114, 129, 156, 168, 169, 173
    };

    private static final java.util.Random rng = new java.util.Random();

    private static EntityPlayerSP sessionPlayer;
    private static World sessionWorld;
    private static int lastTick = Integer.MIN_VALUE;
    private static boolean errorLogged;

    // current clutch path
    private static boolean active;
    private static Vector<PlacementTarget> pendingTargets = new Vector<PlacementTarget>();
    private static final Set<BlockData> placedBlocks = new HashSet<BlockData>();
    private static final Set<BlockData> rejectedBlocks = new HashSet<BlockData>();

    // rotation state
    private static float aimYaw;
    private static float aimPitch;
    private static double savedYaw = -999.0;
    private static double savedPitch = -999.0;
    private static boolean sendSilentRotation;

    // slot / timer state
    private static int previousSlot = -1;
    private static int resetAngleDelayTicks;
    private static int returnDelayTicks;
    private static long lastFailMs;
    private static int rejectedAttempts;
    private static boolean hasLeftGround;
    private static int groundStuckTicks;
    private static int slotSwitchTick = -1;
    private static int idleTicks;
    private static int aimTicks;
    private static long lastDiagMs;
    private static String lastDiag;

    private Clutch() {
    }

    /** Called every frame by the render dispatcher while in a world. */
    public static void tick() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null) {
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        if (player == null) {
            resetInternal(false);
            return;
        }
        if (sessionPlayer != player) {
            sessionPlayer = player;
            resetInternal(false);
        }
        if (sessionWorld != mc.field_71441_e) {
            // World or dimension change: clear the old path and safe state.
            sessionWorld = mc.field_71441_e;
            resetInternal(false);
        }
        if (player.field_70173_aa == lastTick) {
            return;
        }
        lastTick = player.field_70173_aa;
        Module module = ModuleManager.get("Clutch");
        if (module == null || !module.isEnabled() || mc.field_71441_e == null || mc.field_71442_b == null) {
            resetInternal(false);
            return;
        }
        try {
            if (mc.field_71462_r != null) {
                if (active) {
                    resetInternal(true);
                }
                return;
            }
            onTick(mc, player, module, mc.field_71441_e);
        } catch (Throwable t) {
            if (!errorLogged) {
                errorLogged = true;
                System.err.println("[NyxwareNative] clutch tick failed:");
                t.printStackTrace(System.err);
            }
            resetInternal(false);
        }
    }

    /** Rotation sent by the rotation manager while silent aim is active. */
    public static float[] getRotations(float yaw, float pitch) {
        if (!sendSilentRotation) {
            return null;
        }
        return new float[] {aimYaw, aimPitch};
    }

    /** Module display info (Show block count). */
    public static String getInfo() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null) {
            return null;
        }
        Module module = ModuleManager.get("Clutch");
        if (module == null || !module.isEnabled() || !flag(module, S_SHOW_COUNT, false)) {
            return null;
        }
        int count = active ? pendingTargets.size() : countBlocks(mc.field_71439_g, module);
        return String.valueOf(count);
    }

    /** Clears state, called when the module turns off. */
    public static void reset() {
        resetInternal(true);
        sessionPlayer = null;
        sessionWorld = null;
    }

    private static void resetInternal(boolean restore) {
        Minecraft mc = Minecraft.func_71410_x();
        EntityPlayerSP player = mc == null ? null : mc.field_71439_g;
        if (restore && player != null) {
            if (previousSlot >= 0 && flag(ModuleManager.get("Clutch"), S_RETURN_SLOT, true)) {
                PlayerUtils.setSlot(previousSlot, true);
            }
            if (savedYaw != -999.0 && player != null && !sendSilentRotation) {
                player.field_70177_z = (float) savedYaw;
                player.field_70125_A = (float) savedPitch;
            }
        }
        active = false;
        pendingTargets.clear();
        placedBlocks.clear();
        rejectedBlocks.clear();
        sendSilentRotation = false;
        savedYaw = -999.0;
        savedPitch = -999.0;
        previousSlot = -1;
        resetAngleDelayTicks = 0;
        returnDelayTicks = 0;
        rejectedAttempts = 0;
        hasLeftGround = false;
        groundStuckTicks = 0;
        slotSwitchTick = -1;
        idleTicks = 0;
        aimTicks = 0;
    }

    private static void diag(String message) {
        long now = System.currentTimeMillis();
        if (message.equals(lastDiag) && now - lastDiagMs < 1000L) {
            return;
        }
        lastDiag = message;
        lastDiagMs = now;
        System.err.println("[NyxwareNative] clutch: " + message);
    }

    // ------------------------------------------------------------------ tick

    private static void onTick(Minecraft mc, EntityPlayerSP player, Module module, WorldClient world) {
        boolean silentAim = flag(module, S_SILENT, false);
        tickTimers(mc, player, module, silentAim);

        if (active) {
            if (pendingTargets.isEmpty()) {
                finishClutch(module, silentAim);
                return;
            }
            if (player.func_70090_H() || player.func_180799_ab() || player.func_70617_f_()) {
                // In a liquid or on a ladder, stop the active clutch.
                finishClutch(module, silentAim);
                return;
            }
            if (player.field_70122_E) {
                if (hasLeftGround) {
                    // Landed safely after the fall.
                    finishClutch(module, silentAim);
                    return;
                }
                // Still on the starting block: stop if the player does not leave it.
                if (++groundStuckTicks > 5) {
                    finishClutch(module, silentAim);
                    return;
                }
            } else {
                hasLeftGround = true;
                groundStuckTicks = 0;
            }
            tickClutch(mc, player, world, module, silentAim);
            return;
        }

        // Trigger checks
        boolean flying = player.field_71075_bZ.field_75100_b;
        boolean onGround = player.field_70122_E;
        boolean rising = !onGround && player.field_70181_x > 0.0;
        if (flying || player.func_70090_H() || player.func_180799_ab() || player.func_70617_f_()) {
            return;
        }
        if (onGround && player.field_70181_x < 0.0) {
            return;
        }
        boolean staircase = flag(module, S_STAIRCASE, true);
        if (rising) {
            KeyBinding jumpKey = mc.field_71474_y.field_74314_A;
            if (!staircase || !KeyUtils.isDown(jumpKey)) {
                return;
            }
        }
        boolean onVoid = flag(module, S_ON_VOID, true);
        boolean onLethal = flag(module, S_ON_LETHAL, true);
        boolean onBlocks = flag(module, S_ON_BLOCKS, false);
        if (!(onVoid || onLethal || onBlocks)) {
            return;
        }
        double failDelay = num(module, S_FAIL_DELAY, 100.0);
        if (System.currentTimeMillis() - lastFailMs < failDelay) {
            return;
        }
        Inputs inputs = Inputs.capture(player);
        if (!isFallTriggered(mc, player, world, module, inputs, onVoid, onLethal, onBlocks)) {
            diag("fall not triggered (below void/lethal/block threshold)");
            return;
        }
        ItemStack blockItem = findBlockItem(player, module);
        boolean autoLadder = flag(module, S_AUTO_LADDER, true);
        ItemStack ladderItem = autoLadder ? findLadderItem(player) : null;
        if (blockItem == null && ladderItem == null) {
            diag("no block or ladder in the hotbar");
            return;
        }

        failed:
        {
            rejectedBlocks.clear();
            ArrayList<Vec3> positions = new ArrayList<Vec3>();
            Vector<PlacementTarget> path = null;
            if (blockItem != null) {
                path = searchClutchPath(world, player, inputs, positions);
            }
            if ((path == null || path.isEmpty()) && autoLadder && ladderItem != null) {
                ClutchLadderPlanner planner = new ClutchLadderPlanner(world, player,
                        inputs.forward, inputs.strafe, inputs.jump, inputs.sneak, inputs.sprint,
                        placedBlocks, mc.field_71442_b.func_78757_d());
                path = planner.findPlan();
            }
            if (path == null || path.isEmpty()) {
                diag("no clutch path found");
                lastFailMs = System.currentTimeMillis();
                break failed;
            }
            if (flag(module, S_LIMIT, false) && path.size() > (int) num(module, S_MAX, 5.0)) {
                diag("path needs more blocks than Max blocks");
                lastFailMs = System.currentTimeMillis();
                break failed;
            }
            diag("path found: " + path.size() + " block(s)");

            // Start the clutch.
            pendingTargets = new Vector<PlacementTarget>(path);
            placedBlocks.clear();
            active = true;
            rejectedAttempts = 0;
            aimTicks = 0;
            hasLeftGround = !player.field_70122_E;
            groundStuckTicks = 0;
            savedYaw = player.field_70177_z;
            savedPitch = player.field_70125_A;
            aimYaw = player.field_70177_z;
            aimPitch = player.field_70125_A;
            if (previousSlot == -1) {
                previousSlot = player.field_71071_by.field_70461_c;
            }
            returnDelayTicks = (int) Math.round(num(module, S_RETURN_DELAY, 3.0));
            resetAngleDelayTicks = (int) Math.round(num(module, S_RESET_DELAY, 3.0));
            tickClutch(mc, player, world, module, silentAim);
        }
    }

    private static void tickTimers(Minecraft mc, EntityPlayerSP player, Module module, boolean silentAim) {
        if (active) {
            return;
        }
        // Return to the previous slot after the return delay.
        if (previousSlot >= 0) {
            if (!flag(module, S_RETURN_SLOT, true)) {
                previousSlot = -1;
            } else if (returnDelayTicks > 0) {
                --returnDelayTicks;
            } else {
                if (previousSlot < 9) {
                    PlayerUtils.setSlot(previousSlot, true);
                }
                previousSlot = -1;
            }
        }
        // Reset the angle after the reset delay (non silent aim only).
        if (!silentAim && savedYaw != -999.0) {
            if (!flag(module, S_RESET_ANGLE, true)) {
                savedYaw = -999.0;
            } else if (resetAngleDelayTicks > 0) {
                --resetAngleDelayTicks;
            } else {
                float maxStep = flag(module, S_LEGIT, true) ? 12.0f + rng.nextFloat() * 8.0f : 30.0f;
                float yawDelta = ClutchPlacementPathUtils.wrapAngle((float) savedYaw - player.field_70177_z);
                float pitchDelta = (float) savedPitch - player.field_70125_A;
                if (Math.abs(yawDelta) <= maxStep) {
                    player.field_70177_z = (float) savedYaw;
                } else {
                    player.field_70177_z += Math.signum(yawDelta) * maxStep;
                }
                if (Math.abs(pitchDelta) <= maxStep) {
                    player.field_70125_A = (float) savedPitch;
                } else {
                    player.field_70125_A += Math.signum(pitchDelta) * maxStep;
                }
                if (Math.abs(ClutchPlacementPathUtils.wrapAngle((float) savedYaw - player.field_70177_z)) < 0.01f
                        && Math.abs((float) savedPitch - player.field_70125_A) < 0.01f) {
                    savedYaw = -999.0;
                }
            }
        } else if (silentAim) {
            savedYaw = -999.0;
        }
    }

    private static void finishClutch(Module module, boolean silentAim) {
        active = false;
        pendingTargets.clear();
        sendSilentRotation = false;
        rejectedAttempts = 0;
        hasLeftGround = false;
        groundStuckTicks = 0;
        idleTicks = 0;
        aimTicks = 0;
        slotSwitchTick = -1;
        returnDelayTicks = (int) Math.round(num(module, S_RETURN_DELAY, 3.0));
        resetAngleDelayTicks = (int) Math.round(num(module, S_RESET_DELAY, 3.0));
        if (silentAim) {
            savedYaw = -999.0;
        }
    }

    private static void tickClutch(Minecraft mc, EntityPlayerSP player, World world, Module module, boolean silentAim) {
        PlacementTarget target = resolveTarget(world);
        if (target == null) {
            if (pendingTargets.isEmpty()) {
                finishClutch(module, silentAim);
            } else {
                resetInternal(false);
            }
            return;
        }
        if (!selectSlot(player, module, target)) {
            // No usable block or ladder is left; stop instead of staying stuck.
            lastFailMs = System.currentTimeMillis();
            finishClutch(module, silentAim);
            return;
        }
        boolean legit = flag(module, S_LEGIT, true);
        sendSilentRotation = silentAim;

        Vec3 eye = player.func_174824_e(1.0f);
        double reach = mc.field_71442_b.func_78757_d();
        // Only use the rotation the server has already received. A placement packet sent
        // with an unsent rotation is what flagged the old port.
        float sentYaw = RotationManager.lastYaw;
        float sentPitch = RotationManager.lastPitch;
        Vec3 look = RotationUtils.getVectorForRotation(sentYaw, sentPitch);
        Vec3 to = eye.func_72441_c(look.field_72450_a * reach, look.field_72448_b * reach, look.field_72449_c * reach);
        MovingObjectPosition mop = world.func_147447_a(eye, to, false, true, false);
        BlockPos clickPos = null;
        EnumFacing clickFacing = null;
        Vec3 clickVec = null;
        if (isValidHit(mop, target)) {
            clickPos = mop.func_178782_a();
            clickFacing = mop.field_178784_b;
            clickVec = mop.field_72307_f;
        }
        if (clickPos == null && aimTicks >= 2) {
            // The sent rotation can stay behind the aim (slot switch, lag, sensitivity
            // snapping). After a short aim, trace straight at the support face and
            // place anyway instead of waiting forever.
            Vec3 aimPoint = faceCenter(world, target);
            MovingObjectPosition direct = world.func_147447_a(eye, aimPoint, false, true, false);
            if (isValidHit(direct, target)) {
                clickPos = direct.func_178782_a();
                clickFacing = direct.field_178784_b;
                clickVec = direct.field_72307_f;
            }
        }
        boolean looking = clickPos != null;
        // Wait one tick after a slot switch so the server sees the slot change first.
        if (looking && player.field_70173_aa != slotSwitchTick) {
            if (idleTicks > 0) {
                --idleTicks;
                return;
            }
            BlockData placedCell = target.getPlacedBlock();
            AxisAlignedBB cell = new AxisAlignedBB(placedCell.x, placedCell.y, placedCell.z,
                    placedCell.x + 1, placedCell.y + 1, placedCell.z + 1);
            if (player.func_174813_aQ() != null && cell.func_72326_a(player.func_174813_aQ())) {
                // Do not try to place a block inside the player's own body.
                return;
            }
            ItemStack stack = player.field_71071_by.func_70301_a(player.field_71071_by.field_70461_c);
            if (stack == null) {
                return;
            }
            Vec3 hitVec = clickVec != null ? clickVec : faceCenter(world, target);
            boolean placed = mc.field_71442_b.func_178890_a(player, (WorldClient) world, stack,
                    clickPos, clickFacing, hitVec);
            if (placed) {
                player.func_71038_i();
                placedBlocks.add(target.getPlacedBlock());
                pendingTargets.removeElementAt(0);
                rejectedAttempts = 0;
                // On slow falls, sometimes wait one tick like a human click gap.
                if (legit && Math.abs(player.field_70181_x) < 0.6 && rng.nextDouble() < 0.35) {
                    idleTicks = 1;
                }
                if (pendingTargets.isEmpty()) {
                    finishClutch(module, silentAim);
                }
            } else {
                ++rejectedAttempts;
                diag("placement rejected at " + target.getPlacedBlock() + " via " + clickPos + " side " + clickFacing);
                if (rejectedAttempts > 20) {
                    resetInternal(false);
                }
            }
            return;
        }
        ++aimTicks;
        if (aimTicks == 4 && !looking) {
            diag("aiming at " + target.getPlacedBlock() + " but the ray does not see support " + target.supportBlock);
        }

        // Turn toward the next placement point and wait for the next movement packet.
        Vec3 hit = ClutchPlacementPathUtils.findBestPlacementHitPointWithinReach(
                player, world, eye, target, sentYaw, sentPitch, reach);
        if (hit == null) {
            hit = faceCenter(world, target);
        }
        if (legit) {
            hit = jitterHitPoint(world, target, hit);
        }
        target.hitPoint = hit;
        float[] desired = ClutchPlacementPathUtils.lookAt(eye, hit);
        // Small aim wobble so the rotation path is not perfectly straight.
        if (legit) {
            desired[0] += (float) ((rng.nextDouble() - 0.5) * 0.30);
            desired[1] += (float) ((rng.nextDouble() - 0.5) * 0.20);
        }
        double speed = num(module, S_SPEED, 3.5);
        float maxStep = (float) (15.0 + 85.0 * (speed / 10.0));
        float yawDelta = Math.abs(ClutchPlacementPathUtils.wrapAngle(desired[0] - aimYaw));
        float pitchDelta = Math.abs(desired[1] - aimPitch);
        float total = yawDelta + pitchDelta;
        if (total > 0.0f) {
            float ticks = Math.max(1, pendingTargets.size());
            float step = Math.min(maxStep, total / 1.8f / ticks);
            if (legit) {
                step *= 0.85f + rng.nextFloat() * 0.30f;
                // Legit: do not turn faster than a hand can move the mouse.
                step = Math.min(step, 18.0f);
            }
            aimYaw = stepAngle(aimYaw, desired[0], step * (yawDelta / total));
            aimPitch = stepAngle(aimPitch, desired[1], step * (pitchDelta / total));
        }
        float[] fixed = RotationUtils.fixSensitivity(aimYaw, aimPitch, sentYaw, sentPitch);
        aimYaw = fixed[0];
        aimPitch = fixed[1];
        if (aimPitch > 90.0f) {
            aimPitch = 90.0f;
        } else if (aimPitch < -90.0f) {
            aimPitch = -90.0f;
        }
        if (!silentAim) {
            player.field_70177_z = aimYaw;
            player.field_70125_A = aimPitch;
        }
    }

    /** True when a block ray hit clicks the support face or a face that fills the target cell. */
    private static boolean isValidHit(MovingObjectPosition mop, PlacementTarget target) {
        if (mop == null || mop.field_72313_a != MovingObjectPosition.MovingObjectType.BLOCK
                || mop.func_178782_a() == null || mop.field_178784_b == null) {
            return false;
        }
        BlockPos hitPos = mop.func_178782_a();
        EnumFacing side = mop.field_178784_b;
        boolean hitSupport = hitPos.func_177958_n() == target.supportBlock.x
                && hitPos.func_177956_o() == target.supportBlock.y
                && hitPos.func_177952_p() == target.supportBlock.z;
        if (hitSupport) {
            return !target.offsetFromSupport || target.facing == null || side == target.facing;
        }
        // The ray can also land on a neighbour whose clicked face puts the block
        // into the target cell. Both ways are valid placements.
        BlockData placed = target.getPlacedBlock();
        BlockPos adjacent = hitPos.func_177982_a(side.func_82601_c(), side.func_96559_d(), side.func_82599_e());
        return adjacent.func_177958_n() == placed.x
                && adjacent.func_177956_o() == placed.y
                && adjacent.func_177952_p() == placed.z;
    }

    private static PlacementTarget resolveTarget(World world) {
        while (!pendingTargets.isEmpty()) {
            PlacementTarget target = pendingTargets.firstElement();
            if (target == null) {
                pendingTargets.removeElementAt(0);
                continue;
            }
            if (target.offsetFromSupport && ClutchPlacementPathUtils.isReplaceable(world, target.supportBlock)) {
                // The block to click on was removed.
                resetInternal(false);
                return null;
            }
            BlockData placed = target.getPlacedBlock();
            if (placedBlocks.contains(placed) || !ClutchPlacementPathUtils.isReplaceable(world, placed)) {
                placedBlocks.add(placed);
                pendingTargets.removeElementAt(0);
                continue;
            }
            if (!ClutchPlacementPathUtils.isPlacementSpaceClear(world, sessionPlayer, placed)) {
                resetInternal(false);
                return null;
            }
            return target;
        }
        return null;
    }

    // ------------------------------------------------------------- planning

    private static boolean isFallTriggered(Minecraft mc, EntityPlayerSP player, World world, Module module,
                                           Inputs inputs, boolean onVoid, boolean onLethal, boolean onBlocks) {
        ClutchSim.State state = ClutchSim.capture(player);
        int requiredGroundTicks = onBlocks ? 3 : 1;
        int groundedTicks = 0;
        BlockData landing = null;
        for (int tick = 0; tick <= 60; ++tick) {
            ClutchSim.tick(world, state, inputs.forward, inputs.strafe, inputs.jump, inputs.sneak, inputs.sprint);
            int bx = MathHelper.func_76128_c(state.x);
            int by = MathHelper.func_76128_c(state.y - 0.015625);
            int bz = MathHelper.func_76128_c(state.z);
            BlockData feet = new BlockData(bx, by, bz);
            boolean special = isSpecialLandingBlock(world, feet);
            if (state.onGround || special) {
                ++groundedTicks;
                if (landing == null) {
                    landing = feet;
                }
                if (groundedTicks >= requiredGroundTicks) {
                    break;
                }
            } else {
                landing = null;
                groundedTicks = 0;
            }
            if (state.y <= 0.0) {
                landing = null;
                break;
            }
        }
        if (landing == null) {
            return onVoid;
        }
        if (onLethal && player.field_70163_u - (double) landing.y - 3.0 > (double) player.func_110143_aJ()) {
            return true;
        }
        if (onBlocks && player.field_70163_u - (double) (landing.y + 1) >= num(module, S_BLOCKS, 6.0)) {
            return true;
        }
        return false;
    }

    private static boolean isSpecialLandingBlock(World world, BlockData data) {
        Block block = ClutchPlacementPathUtils.blockAt(world, data);
        return block instanceof BlockLadder || block instanceof BlockVine;
    }

    private static Vector<PlacementTarget> searchClutchPath(World world, EntityPlayerSP player,
                                                            Inputs inputs, ArrayList<Vec3> candidatePositions) {
        ClutchSim.State state = ClutchSim.capture(player);
        HashMap<BlockData, Set<BlockData>> graphMap = new HashMap<BlockData, Set<BlockData>>();
        HashMap<BlockData, Double> pathScores = new HashMap<BlockData, Double>();
        HashSet<BlockData> supportBlocks = new HashSet<BlockData>();
        int lowestYOffset = player.field_70122_E ? -2 : (player.field_70181_x > 0.0 ? -3 : -1);
        int simulatedTicks = 0;

        for (int tick = 0; tick <= 80; ++tick) {
            candidatePositions.add(new Vec3(state.x, state.y, state.z));
            int px = MathHelper.func_76128_c(state.x);
            int py = MathHelper.func_76128_c(state.y);
            int pz = MathHelper.func_76128_c(state.z);
            double feetY = state.y;
            for (int yOff = 0; yOff >= lowestYOffset; --yOff) {
                for (int radius = 0; radius < 4; ++radius) {
                    for (int dx = -radius; dx <= radius; ++dx) {
                        for (int dz = -radius; dz <= radius; ++dz) {
                            if (Math.abs(dx) != radius && Math.abs(dz) != radius) {
                                continue;
                            }
                            BlockData cand = new BlockData(px + dx, py + yOff, pz + dz);
                            if (rejectedBlocks.contains(cand)) {
                                continue;
                            }
                            Block block = ClutchPlacementPathUtils.blockAt(world, cand);
                            if (ClutchPlacementPathUtils.isLiquid(block)
                                    || !ClutchPlacementPathUtils.isSolidBlock(block)) {
                                rejectedBlocks.add(cand);
                                continue;
                            }
                            if ((double) (cand.y + 1) > feetY + 0.001) {
                                continue;
                            }
                            boolean placeable = supportBlocks.contains(cand)
                                    || (!ClutchPlacementPathUtils.isReplaceable(world, cand)
                                        && !ClutchPlacementPathUtils.isBlacklistedPlacementBlock(block));
                            if (!placeable) {
                                rejectedBlocks.add(cand);
                                continue;
                            }
                            supportBlocks.add(cand);
                            if (!graphMap.containsKey(cand)) {
                                graphMap.put(cand, new HashSet<BlockData>());
                            }
                            if (!pathScores.containsKey(cand)) {
                                double dxp = (cand.x + 0.5) - player.field_70165_t;
                                double dzp = (cand.z + 0.5) - player.field_70161_v;
                                pathScores.put(cand, Math.sqrt(dxp * dxp + dzp * dzp));
                            }
                        }
                    }
                }
            }
            // Simulate the next tick, like the reference falling simulation.
            ClutchSim.tick(world, state, inputs.forward, inputs.strafe, inputs.jump, inputs.sneak, inputs.sprint);
            ++simulatedTicks;
            if (state.motionY <= 0.0) {
                int landingY = MathHelper.func_76128_c(state.y) - 1;
                BlockData landingBlock = new BlockData(MathHelper.func_76128_c(state.x), landingY,
                        MathHelper.func_76128_c(state.z));
                for (BlockData support : graphMap.keySet()) {
                    if (landingY != support.y || support.equals(landingBlock)) {
                        continue;
                    }
                    int distance = Math.abs(support.x - landingBlock.x)
                            + Math.abs(support.z - landingBlock.z) - 1;
                    if (distance <= simulatedTicks) {
                        graphMap.get(support).add(landingBlock);
                    }
                }
            }
            if (state.y <= 0.0 || state.onGround) {
                break;
            }
        }

        // Pick one reachable landing cell per support block, nearest first.
        ArrayList<BlockData[]> pairs = new ArrayList<BlockData[]>();
        HashMap<BlockData[], Double> pairScores = new HashMap<BlockData[], Double>();
        for (BlockData support : graphMap.keySet()) {
            Set<BlockData> landingBlocks = graphMap.get(support);
            if (landingBlocks == null || landingBlocks.isEmpty()) {
                continue;
            }
            BlockData bestTarget = null;
            int bestDistance = Integer.MAX_VALUE;
            for (BlockData target : landingBlocks) {
                if (!ClutchPlacementPathUtils.isReplaceable(world, target)) {
                    continue;
                }
                int distance = Math.abs(support.x - target.x) + Math.abs(support.y - target.y)
                        + Math.abs(support.z - target.z);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    bestTarget = target;
                }
            }
            if (bestTarget == null || bestTarget.y != support.y) {
                continue;
            }
            BlockData[] pair = new BlockData[] {support, bestTarget};
            Double supportScore = pathScores.get(support);
            pairs.add(pair);
            pairScores.put(pair, bestDistance + (supportScore == null ? 0.0 : supportScore));
        }
        if (pairs.isEmpty()) {
            return null;
        }
        pairs.sort(new java.util.Comparator<BlockData[]>() {
            @Override
            public int compare(BlockData[] a, BlockData[] b) {
                return Double.compare(pairScores.get(a), pairScores.get(b));
            }
        });

        ArrayList<Vector<PlacementTarget>> candidates = new ArrayList<Vector<PlacementTarget>>();
        HashMap<Vector<PlacementTarget>, Double> scores = new HashMap<Vector<PlacementTarget>, Double>();
        int planned = 0;
        for (BlockData[] pair : pairs) {
            if (planned++ >= 6) {
                break;
            }
            BlockData support = pair[0];
            BlockData target = pair[1];
            int baseDepth = Math.abs(support.x - target.x);
            int verticalDepth = Math.abs(support.y - target.y);
            int extraDepth = Math.abs(support.z - target.z);
            ClutchPlacementSearchStrategy strategy = new ClutchPlacementSearchStrategy(
                    baseDepth, verticalDepth, extraDepth, world, player, candidatePositions, placedBlocks);
            Vector<PlacementTarget> path = new ClutchSearchPlanner(strategy).findPath(support, target);
            if (path == null || path.isEmpty() || !path.lastElement().getPlacedBlock().equals(target)) {
                continue;
            }
            if (path.size() > simulatedTicks) {
                continue;
            }
            double score = path.size() * 1000.0 + pairScores.get(pair) * 10.0;
            candidates.add(path);
            scores.put(path, score);
        }
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort(new java.util.Comparator<Vector<PlacementTarget>>() {
            @Override
            public int compare(Vector<PlacementTarget> a, Vector<PlacementTarget> b) {
                return Double.compare(scores.get(a), scores.get(b));
            }
        });
        int checked = 0;
        for (Vector<PlacementTarget> path : candidates) {
            if (checked++ >= 4) {
                break;
            }
            boolean valid = true;
            for (PlacementTarget t : path) {
                BlockData cell = t.getPlacedBlock();
                if (!ClutchPlacementPathUtils.isReplaceable(world, cell)
                        || !ClutchPlacementPathUtils.isPlacementSpaceClear(world, player, cell)) {
                    valid = false;
                    break;
                }
            }
            if (valid) {
                return path;
            }
        }
        return null;
    }

    /** Scores a placement path against the simulated fall positions (reference scorePlacementPath). */
    public static int scorePlacementPath(ArrayList<Vec3> candidatePositions, World world, Vector<PlacementTarget> path) {
        if (path == null || path.isEmpty()) {
            return Integer.MAX_VALUE;
        }
        Stack<PlacementTarget> remaining = new Stack<PlacementTarget>();
        for (PlacementTarget target : path) {
            remaining.push(target);
        }
        boolean noTargetReached = true;
        double score = path.size() * 100.0;
        for (Vec3 position : candidatePositions) {
            if (remaining.isEmpty()) {
                break;
            }
            PlacementTarget target = remaining.peek();
            Vec3 eye = new Vec3(position.field_72450_a, position.field_72448_b + 1.62, position.field_72449_c);
            if (ClutchPlacementPathUtils.isBlockFaceVisible(eye, world, target.supportBlock, target.facing)) {
                remaining.pop();
                noTargetReached = false;
            } else {
                score += 100000.0;
            }
            BlockData placed = target.getPlacedBlock();
            double dx = (placed.x + 0.5) - eye.field_72450_a;
            double dz = (placed.z + 0.5) - eye.field_72449_c;
            score += Math.sqrt(dx * dx + dz * dz) * 50000.0;
        }
        score += remaining.size() * 100000.0;
        if (noTargetReached) {
            return Integer.MAX_VALUE;
        }
        return (int) score;
    }

    // ---------------------------------------------------------- slot selection

    private static ItemStack findBlockItem(EntityPlayerSP player, Module module) {
        int slot = findBestBlockSlot(player, module);
        return slot < 0 ? null : player.field_71071_by.func_70301_a(slot);
    }

    private static ItemStack findLadderItem(EntityPlayerSP player) {
        for (int i = 0; i < 9; ++i) {
            ItemStack stack = player.field_71071_by.func_70301_a(i);
            if (isLadderStack(stack)) {
                return stack;
            }
        }
        return null;
    }

    private static boolean isLadderStack(ItemStack stack) {
        if (stack == null || !(stack.func_77973_b() instanceof ItemBlock)) {
            return false;
        }
        return Block.func_149682_b(((ItemBlock) stack.func_77973_b()).func_179223_d()) == 65;
    }

    private static int findBestBlockSlot(EntityPlayerSP player, Module module) {
        boolean blacklist = flag(module, S_BLACKLIST, true);
        boolean whitelist = flag(module, S_HELD_WHITELIST, false);
        boolean autoLadder = flag(module, S_AUTO_LADDER, true);
        int current = player.field_71071_by.field_70461_c;
        int bestSlot = -1;
        int bestScore = Integer.MAX_VALUE;
        for (int i = 0; i < 9; ++i) {
            ItemStack stack = player.field_71071_by.func_70301_a(i);
            if (stack == null || !(stack.func_77973_b() instanceof ItemBlock)) {
                continue;
            }
            if (autoLadder && isLadderStack(stack)) {
                continue;
            }
            Block block = ((ItemBlock) stack.func_77973_b()).func_179223_d();
            if (blacklist && ClutchPlacementPathUtils.isBlacklistedPlacementBlock(block)) {
                continue;
            }
            boolean allowed = !whitelist || i == current;
            if (!allowed) {
                continue;
            }
            int id = Block.func_149682_b(block);
            int score = 1000 + i;
            for (int p = 0; p < PREFERRED_BLOCK_IDS.length; ++p) {
                if (PREFERRED_BLOCK_IDS[p] == id) {
                    score = p;
                    break;
                }
            }
            if (score < bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private static boolean selectSlot(EntityPlayerSP player, Module module, PlacementTarget target) {
        int slot;
        if (target.ladderPlacement) {
            slot = -1;
            for (int i = 0; i < 9; ++i) {
                if (isLadderStack(player.field_71071_by.func_70301_a(i))) {
                    slot = i;
                    break;
                }
            }
        } else {
            slot = findBestBlockSlot(player, module);
        }
        if (slot < 0) {
            return false;
        }
        if (slot != player.field_71071_by.field_70461_c) {
            if (previousSlot == -1) {
                previousSlot = player.field_71071_by.field_70461_c;
            }
            PlayerUtils.setSlot(slot, true);
            slotSwitchTick = player.field_70173_aa;
        }
        return true;
    }

    private static int countBlocks(EntityPlayerSP player, Module module) {
        if (player == null) {
            return 0;
        }
        boolean blacklist = flag(module, S_BLACKLIST, true);
        boolean whitelist = flag(module, S_HELD_WHITELIST, false);
        boolean autoLadder = flag(module, S_AUTO_LADDER, true);
        int current = player.field_71071_by.field_70461_c;
        int count = 0;
        for (int i = 0; i < 9; ++i) {
            if (whitelist && i != current) {
                continue;
            }
            ItemStack stack = player.field_71071_by.func_70301_a(i);
            if (stack == null || !(stack.func_77973_b() instanceof ItemBlock)) {
                continue;
            }
            if (autoLadder && isLadderStack(stack)) {
                continue;
            }
            Block block = ((ItemBlock) stack.func_77973_b()).func_179223_d();
            if (blacklist && ClutchPlacementPathUtils.isBlacklistedPlacementBlock(block)) {
                continue;
            }
            count += stack.field_77994_a;
        }
        return count;
    }

    // ---------------------------------------------------------------- helpers

    private static final class Inputs {
        float forward;
        float strafe;
        boolean jump;
        boolean sneak;
        boolean sprint;

        static Inputs capture(EntityPlayerSP player) {
            Inputs in = new Inputs();
            in.forward = player.field_71158_b.field_78900_b;
            in.strafe = player.field_71158_b.field_78902_a;
            in.jump = player.field_71158_b.field_78901_c;
            in.sneak = player.field_71158_b.field_78899_d;
            in.sprint = player.func_70051_ag();
            return in;
        }
    }

    private static Vec3 jitterHitPoint(World world, PlacementTarget target, Vec3 hit) {
        net.minecraft.util.AxisAlignedBB bounds = ClutchPlacementPathUtils.blockBounds(world, target.supportBlock);
        double jx = (rng.nextDouble() - 0.5) * 0.24;
        double jy = (rng.nextDouble() - 0.5) * 0.24;
        double jz = (rng.nextDouble() - 0.5) * 0.24;
        double x = hit.field_72450_a;
        double y = hit.field_72448_b;
        double z = hit.field_72449_c;
        EnumFacing facing = target.facing;
        if (facing == null) {
            return hit;
        }
        if (facing.func_82601_c() != 0) {
            y += jy;
            z += jz;
        } else if (facing.func_96559_d() != 0) {
            x += jx;
            z += jz;
        } else {
            x += jx;
            y += jy;
        }
        double margin = 0.03;
        x = MathHelper.func_151237_a(x, bounds.field_72340_a + margin, bounds.field_72336_d - margin);
        y = MathHelper.func_151237_a(y, bounds.field_72338_b + margin, bounds.field_72337_e - margin);
        z = MathHelper.func_151237_a(z, bounds.field_72339_c + margin, bounds.field_72334_f - margin);
        return new Vec3(x, y, z);
    }

    private static Vec3 faceCenter(World world, PlacementTarget target) {
        net.minecraft.util.AxisAlignedBB bounds = ClutchPlacementPathUtils.blockBounds(world, target.supportBlock);
        double x = (bounds.field_72340_a + bounds.field_72336_d) / 2.0;
        double y = (bounds.field_72338_b + bounds.field_72337_e) / 2.0;
        double z = (bounds.field_72339_c + bounds.field_72334_f) / 2.0;
        if (target.facing != null) {
            x += target.facing.func_82601_c() * 0.45;
            y += target.facing.func_96559_d() * 0.45;
            z += target.facing.func_82599_e() * 0.45;
        }
        return new Vec3(x, y, z);
    }

    private static float stepAngle(float current, float target, float maxStep) {
        float delta = ClutchPlacementPathUtils.wrapAngle(target - current);
        if (Math.abs(delta) <= maxStep) {
            return target;
        }
        return current + Math.signum(delta) * maxStep;
    }

    private static boolean flag(Module module, String name, boolean def) {
        if (module == null) {
            return def;
        }
        for (Setting setting : module.settings) {
            if (!name.equals(setting.name)) {
                continue;
            }
            if (setting instanceof ButtonSetting) {
                return ((ButtonSetting) setting).enabled;
            }
        }
        return def;
    }

    private static double num(Module module, String name, double def) {
        if (module == null) {
            return def;
        }
        for (Setting setting : module.settings) {
            if (!name.equals(setting.name)) {
                continue;
            }
            if (setting instanceof SliderSetting) {
                return ((SliderSetting) setting).value;
            }
        }
        return def;
    }
}
