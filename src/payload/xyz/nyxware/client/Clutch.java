package xyz.nyxware.client;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.Setting;
import xyz.nyxware.module.setting.SliderSetting;

/**
 * Clutch, a standalone port of the classic clutch module behaviour.
 *
 * The original module cannot run here: it needs its own framework, native
 * bridge and bytecode injection.  This class carries the module behaviour over
 * to the Nyxware payload: it keeps the same settings, predicts the fall with a
 * simulated player tick, searches a block placement path, executes the placements
 * with rotation control, and falls back to a ladder rescue.
 *
 * Called every frame by xyz.nyxware.client.RenderDispatcher#tick; the module only
 * runs its own logic at 20 ticks per second.
 */
public final class Clutch {

    private static final String MODULE = "Clutch";
    private static final String SET_ON_VOID = "On void";
    private static final String SET_ON_LETHAL = "On lethal fall";
    private static final String SET_ON_BLOCKS = "On more than x blocks";
    private static final String SET_MIN_BLOCKS = "Min blocks";
    private static final String SET_MAX_BLOCKS = "Max blocks";
    private static final String SET_RETURN_SLOT = "Return to slot";
    private static final String SET_RESET_ANGLE = "Reset angle";
    private static final String SET_ROT_SMOOTHING = "Rotation smoothing";
    private static final String SET_MAX_PLACED = "Max placed";
    private static final String SET_PLACE_COOLDOWN = "Place cooldown";
    private static final String SET_DEBUG = "Debug logging";
    private static final String SET_AUTO_LADDER = "Auto ladder";
    private static final String SET_SILENT_AIM = "Silent aim";
    private static final String SET_STAIRCASE = "Allow staircase up";
    private static final String SET_LIMIT_BLOCKS = "Limit blocks";
    private static final String SET_FAIL_DELAY = "Fail delay";
    private static final String SET_RETURN_DELAY = "Return delay";
    private static final String SET_RESET_DELAY = "Reset angle delay";
    private static final String SET_SPEED = "Speed";
    private static final String SET_BLACKLIST = "Blacklist";
    private static final String SET_WHITELIST = "Held whitelist";

    private static final int DOWN = 0;
    private static final int UP = 1;
    private static final int NORTH = 2;
    private static final int SOUTH = 3;
    private static final int WEST = 4;
    private static final int EAST = 5;

    private static final int[][] FACING = {
            {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };

    private static final float WIDTH = 0.6F;
    private static final float HEIGHT = 1.8F;
    private static final double REACH = 4.5D;
    private static final double EYE_HEIGHT = 1.62D;
    private static final int MAX_FAILURES = 12;
    private static final int TICK_MS = 50;
    private static final int SEARCH_RADIUS = 4;
    private static final int SEARCH_DEPTH = 40;
    private static final int PREDICT_TICKS = 120;

    private static final String[] DEFAULT_BLACKLIST = {
            "Dispenser", "Note Block", "Cobweb", "TNT", "Monster Spawner", "Enchantment Table",
            "Jukebox", "Melon", "Command Block", "Anvil", "Glass Pane", "Iron Bars", "Ice",
            "Packed Ice", "Beacon", "Rail", "Ladder", "Snow", "Chest", "Torch", "Lever",
            "Button", "Cactus", "Carpet", "Sapling", "Cake", "Bed", "Door", "Furnace"
    };

    private static final String[] PREFERRED_BLOCKS = {
            "Wool", "Stone", "Wood Planks", "Red Sandstone", "Stained Clay", "End Stone", "Obsidian"
    };

    private static boolean resolved;
    private static boolean available;

    private static Class<?> mcClass;
    private static Method getMinecraft;
    private static Field thePlayer;
    private static Field theWorld;
    private static Field currentScreen;
    private static Field playerController;
    private static Field posX;
    private static Field posY;
    private static Field posZ;
    private static Field motionX;
    private static Field motionY;
    private static Field motionZ;
    private static Field onGround;
    private static Field rotationYaw;
    private static Field rotationPitch;
    private static Field inventory;
    private static Field currentItem;
    private static Field fallDistance;
    private static Field isInWater;
    private static Field sneaking;
    private static Field moveForwardInput;
    private static Field moveStrafeInput;
    private static Field gameSettings;
    private static Method getHealth;
    private static Method getStackInSlot;
    private static Method getItemOfStack;
    private static Method getBlockName;
    private static Method getDisplayName;
    private static Class<?> itemBlockClass;
    private static Method getBlockOfItem;
    private static Method getBlockState;
    private static Method getBlockOfState;
    private static Method getMaterialOfBlock;
    private static Method isSolidMaterial;
    private static Method isAirBlock;
    private static Class<?> blockPosClass;
    private static Constructor<?> blockPosCtor;
    private static Method blockPosGetX;
    private static Method blockPosGetY;
    private static Method blockPosGetZ;
    private static Class<?> vec3Class;
    private static Constructor<?> vec3Ctor;
    private static Class<?> enumFacingClass;
    private static Object[] facings;
    private static Method rightClick;
    private static Method sendChatMessage;
    private static Object airBlock;
    private static float baseMoveSpeed = 0.1F;

    private static boolean active;
    private static boolean disabled;
    private static int failures;
    private static int tickCounter;
    private static long lastFrameNanos;
    private static long lastTickMs;

    private static List<Target> plan = new ArrayList<Target>();
    private static int planIndex;
    private static boolean ladderPlan;
    private static boolean ladderPlaced;
    private static double ladderCatchX;
    private static double ladderCatchZ;
    private static int placed;
    private static long lastPlaceMs;
    private static float aimYaw;
    private static float aimPitch;
    private static float originalYaw;
    private static float originalPitch;
    private static int originalSlot = -1;
    private static int returnDelayTicks;
    private static int resetDelayTicks;
    private static int failDelayTicks;
    private static long lastFailMs;
    private static boolean silentAim;
    private static double planLandingY = -1.0D;
    private static final Set<String> finalBlockNames = new HashSet<String>();

    private Clutch() {
    }

    /** Entry point, called once per frame from the render dispatcher. */
    public static void tick() {
        if (!resolve()) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        if (lastTickMs != 0L && nowMs - lastTickMs < TICK_MS) {
            return;
        }
        lastTickMs = nowMs;
        if (disabled) {
            return;
        }
        try {
            tickCounter++;
            run();
        } catch (Throwable t) {
            failures++;
            if (failures >= MAX_FAILURES) {
                disabled = true;
                finish(true);
                log("[Clutch] disabled after repeated failures: " + t);
            }
        }
    }

    private static void run() throws Exception {
        Object mc = getMinecraft.invoke(null);
        if (mc == null) {
            finish(true);
            return;
        }
        Module module = ModuleManager.get(MODULE);
        boolean enabled = module != null && module.enabled;
        if (currentScreen.get(mc) != null || !enabled) {
            finish(enabled);
            return;
        }
        Object player = thePlayer.get(mc);
        Object world = theWorld.get(mc);
        if (player == null || world == null) {
            finish(true);
            return;
        }
        silentAim = toggle(module, SET_SILENT_AIM, false);
        tickDelays(module, player);

        if (active) {
            continueClutch(module, mc, player, world);
            return;
        }
        if (plan == null || plan.isEmpty()) {
            if (failDelayTicks > 0) {
                failDelayTicks--;
                return;
            }
            double health = ((Number) getHealth.invoke(player)).doubleValue();
            Sim sim = new Sim(player);
            boolean standing = onGround.getBoolean(player);
            double motion = motionY.getDouble(player);
            if (standing && motion == 0.0D) {
                return;
            }
            Prediction prediction = sim.predict(world);
            if (!triggered(module, player, sim, prediction, health)) {
                return;
            }
            if (!startClutch(module, player, world, sim, prediction)) {
                return;
            }
        }
        continueClutch(module, mc, player, world);
    }

    // ---------------------------------------------------------------- triggers

    private static boolean triggered(Module module, Object player, Sim sim, Prediction prediction,
                                     double health) {
        boolean onVoid = toggle(module, SET_ON_VOID, true);
        boolean onLethal = toggle(module, SET_ON_LETHAL, true);
        boolean onBlocks = toggle(module, SET_ON_BLOCKS, false);
        if (!onVoid && !onLethal && !onBlocks) {
            return false;
        }
        if (!prediction.landed) {
            return onVoid;
        }
        double drop = sim.y - (prediction.blockY + 1.0D);
        if (drop <= 0.0D) {
            return false;
        }
        if (onLethal) {
            double damage = drop - 3.0D;
            if (damage > 0.0D && damage + 1.5D >= health) {
                return true;
            }
        }
        if (onBlocks) {
            double min = setting(module, SET_MIN_BLOCKS, 3.0D);
            double max = setting(module, SET_MAX_BLOCKS, 40.0D);
            if (drop > min && drop <= max) {
                return true;
            }
        }
        return false;
    }

    private static boolean startClutch(Module module, Object player, Object world, Sim sim,
                                       Prediction prediction) throws Exception {
        if (toggle(module, SET_WHITELIST, false)) {
            Object held = getStackInSlot.invoke(inventory.get(player), currentItem.getInt(inventory.get(player)));
            if (!isPlaceableBlock(held)) {
                return false;
            }
        }
        int slot = findBlockSlot(module, player);
        int ladderSlot = findLadderSlot(player);
        if (slot < 0 && (ladderSlot < 0 || !toggle(module, SET_AUTO_LADDER, true))) {
            return false;
        }
        List<Target> found = slot >= 0 ? searchPlan(module, player, world, sim, prediction) : null;
        ladderPlan = false;
        ladderPlaced = false;
        if (found == null || found.isEmpty()) {
            if (ladderSlot >= 0 && toggle(module, SET_AUTO_LADDER, true)) {
                found = ladderPlan(player, world, sim, prediction);
                ladderPlan = found != null && !found.isEmpty();
            }
        }
        if (found == null || found.isEmpty()) {
            lastFailMs = System.currentTimeMillis();
            failDelayTicks = (int) Math.max(1, Math.round(setting(module, SET_FAIL_DELAY, 100.0D) / (double) TICK_MS));
            if (debug(module)) {
                log("[Clutch] no path found");
            }
            return false;
        }
        if (toggle(module, SET_LIMIT_BLOCKS, false)) {
            int max = (int) setting(module, SET_MAX_PLACED, 10.0D);
            int blocks = 0;
            for (Target target : found) {
                if (!target.ladder) {
                    blocks++;
                }
            }
            if (blocks > max) {
                log("[Clutch] needs " + blocks + " blocks (max " + max + ")");
                return false;
            }
        }
        if (toggle(module, SET_BLACKLIST, true)) {
            // targets are already filtered against the blacklist
        }
        plan = found;
        planIndex = 0;
        placed = 0;
        lastPlaceMs = 0L;
        ladderPlaced = false;
        originalSlot = currentItem.getInt(inventory.get(player));
        originalYaw = rotationYaw.getFloat(player);
        originalPitch = rotationPitch.getFloat(player);
        aimYaw = originalYaw;
        aimPitch = originalPitch;
        planLandingY = prediction.landed ? prediction.blockY + 1.0D : -1.0D;
        active = true;
        if (debug(module)) {
            log("[Clutch] path with " + found.size() + " targets, slot " + slot
                    + (ladderPlan ? " (ladder)" : ""));
        }
        return true;
    }

    // ------------------------------------------------------------- execution

    private static void continueClutch(Module module, Object mc, Object player, Object world)
            throws Exception {
        if (!active) {
            return;
        }
        boolean sameSlot = toggle(module, SET_RETURN_SLOT, true);
        boolean sameAngle = toggle(module, SET_RESET_ANGLE, true);
        if (onGround.getBoolean(player)) {
            finish(sameSlot || sameAngle);
            return;
        }
        if (ladderPlan && ladderPlaced) {
            boolean onLadder = isLadderAt(world, player);
            if (onLadder) {
                finish(sameSlot || sameAngle);
                return;
            }
        }
        while (planIndex < plan.size()) {
            Target target = plan.get(planIndex);
            if (!isAir(world, target.px, target.py, target.pz)) {
                planIndex++;
                continue;
            }
            if (!isSupport(world, target.sx, target.sy, target.sz)) {
                Target replacement = reSupport(world, target);
                if (replacement == null) {
                    planIndex++;
                    continue;
                }
                target = replacement;
                plan.set(planIndex, target);
            }
            break;
        }
        if (planIndex >= plan.size()) {
            if (ladderPlan) {
                ladderPlaced = true;
                ladderCatchX = posX.getDouble(player);
                ladderCatchZ = posZ.getDouble(player);
            }
            return;
        }
        Target target = plan.get(planIndex);
        double eyeX = posX.getDouble(player);
        double eyeY = posY.getDouble(player) + EYE_HEIGHT;
        double eyeZ = posZ.getDouble(player);
        double distance = Math.sqrt(sq(target.hx - eyeX) + sq(target.hy - eyeY) + sq(target.hz - eyeZ));
        if (distance > REACH) {
            return;
        }
        double[] angles = aim(eyeX, eyeY, eyeZ, target.hx, target.hy, target.hz);
        double smoothing = setting(module, SET_ROT_SMOOTHING, 6.0D);
        double speed = setting(module, SET_SPEED, 3.5D);
        double maxStep = 15.0D + 85.0D * (speed / 10.0D);
        double factor = 1.0D - Math.min(0.9D, smoothing / 10.0D);
        double step = Math.max(2.0D, maxStep * factor);
        aimYaw = (float) (aimYaw + wrap(angles[0] - aimYaw) * Math.min(1.0D, step / Math.max(1.0D, Math.abs(wrap(angles[0] - aimYaw)))));
        aimPitch = (float) (aimPitch + (angles[1] - aimPitch) * Math.min(1.0D, step / Math.max(1.0D, Math.abs(angles[1] - aimPitch))));
        rotationYaw.setFloat(player, aimYaw);
        rotationPitch.setFloat(player, aimPitch);
        boolean aimed = Math.abs(wrap(angles[0] - aimYaw)) < 3.0D
                && Math.abs(angles[1] - aimPitch) < 3.0D;
        if (!aimed) {
            return;
        }
        long cooldown = (long) setting(module, SET_PLACE_COOLDOWN, 40.0D);
        long now = System.currentTimeMillis();
        if (lastPlaceMs != 0L && now - lastPlaceMs < cooldown) {
            return;
        }
        int slot = target.ladder ? findLadderSlot(player) : findBlockSlot(module, player);
        if (slot < 0) {
            return;
        }
        Object inv = inventory.get(player);
        if (currentItem.getInt(inv) != slot) {
            currentItem.setInt(inv, slot);
        }
        Object stack = getStackInSlot.invoke(inv, slot);
        Object controller = playerController.get(mc);
        Object hit = vec3Ctor.newInstance(target.hx, target.hy, target.hz);
        Object pos = blockPosCtor.newInstance(target.sx, target.sy, target.sz);
        Object accepted = rightClick.invoke(controller, player, world, stack, pos, facings[target.face], hit);
        if (Boolean.TRUE.equals(accepted)) {
            placed++;
            lastPlaceMs = now;
            planIndex++;
            if (debug(module)) {
                log("[Clutch] placed " + target.px + " " + target.py + " " + target.pz
                        + " placed=" + placed);
            }
        }
        int maxPlaced = (int) setting(module, SET_MAX_PLACED, 10.0D);
        if (toggle(module, SET_LIMIT_BLOCKS, false) && placed >= maxPlaced) {
            plan = new ArrayList<Target>();
        }
    }

    private static Target reSupport(Object world, Target target) throws Exception {
        for (int face = 0; face < 6; face++) {
            int sx = target.px - FACING[face][0];
            int sy = target.py - FACING[face][1];
            int sz = target.pz - FACING[face][2];
            if (isSupport(world, sx, sy, sz)) {
                double[] hit = hitPoint(sx, sy, sz, face);
                return new Target(sx, sy, sz, target.px, target.py, target.pz, face, hit[0], hit[1], hit[2],
                        target.ladder);
            }
        }
        return null;
    }

    private static void tickDelays(Module module, Object player) throws Exception {
        if (active) {
            return;
        }
        if (returnDelayTicks > 0) {
            returnDelayTicks--;
            if (returnDelayTicks == 0 && originalSlot >= 0 && toggle(module, SET_RETURN_SLOT, true)) {
                Object inv = inventory.get(player);
                currentItem.setInt(inv, originalSlot);
                originalSlot = -1;
            }
        }
        if (resetDelayTicks > 0) {
            resetDelayTicks--;
            if (resetDelayTicks == 0 && toggle(module, SET_RESET_ANGLE, true)) {
                rotationYaw.setFloat(player, originalYaw);
                rotationPitch.setFloat(player, originalPitch);
            }
        }
    }

    private static void finish(boolean restore) {
        if (!active) {
            return;
        }
        active = false;
        plan = new ArrayList<Target>();
        planIndex = 0;
        ladderPlan = false;
        ladderPlaced = false;
        placed = 0;
        lastPlaceMs = 0L;
        if (restore && resolved) {
            try {
                Object mc = getMinecraft.invoke(null);
                Object player = mc == null ? null : thePlayer.get(mc);
                Module module = ModuleManager.get(MODULE);
                if (player != null && module != null) {
                    returnDelayTicks = toggle(module, SET_RETURN_SLOT, true)
                            ? (int) Math.round(setting(module, SET_RETURN_DELAY, 3.0D)) : 0;
                    resetDelayTicks = toggle(module, SET_RESET_ANGLE, true) && !silentAim
                            ? (int) Math.round(setting(module, SET_RESET_DELAY, 3.0D)) : 0;
                    if (returnDelayTicks <= 0 && originalSlot >= 0) {
                        currentItem.setInt(inventory.get(player), originalSlot);
                        originalSlot = -1;
                    }
                    if (resetDelayTicks <= 0 && !silentAim) {
                        rotationYaw.setFloat(player, originalYaw);
                        rotationPitch.setFloat(player, originalPitch);
                    }
                }
            } catch (Throwable ignored) {
                // the module is already inactive; a failed restore must not throw again
            }
        }
    }

    // ---------------------------------------------------------------- planning

    private static List<Target> searchPlan(Module module, Object player, Object world, Sim sim,
                                           Prediction prediction) throws Exception {
        List<double[]> path = sim.positions;
        int from = Math.min(2, Math.max(0, path.size() - 1));
        int to = prediction.landed ? Math.max(from, prediction.tick - 1) : Math.min(path.size() - 1, from + 30);
        for (int tick = from; tick <= to; tick++) {
            double[] position = path.get(tick);
            int cellY = (int) Math.floor(position[1]) - 1;
            int cellX = (int) Math.floor(position[0]);
            int cellZ = (int) Math.floor(position[2]);
            List<Target> chain = chainTo(module, world, cellX, cellY, cellZ, position, player);
            if (chain != null && !chain.isEmpty()) {
                return chain;
            }
        }
        return null;
    }

    /**
     * Builds a placement chain that ends under the given feet position.  Cells are
     * found backwards from the landing cell to a cell whose block face can be seen
     * from the player's future eye positions.
     */
    private static List<Target> chainTo(Module module, Object world, int goalX, int goalY, int goalZ,
                                        double[] feet, Object player) throws Exception {
        if (goalY < 0 || !isAir(world, goalX, goalY, goalZ)) {
            return null;
        }
        if (isSolid(world, goalX, goalY - 1, goalZ)) {
            return null; // already standing on ground there
        }
        double eyeX = feet[0];
        double eyeY = feet[1] + EYE_HEIGHT;
        double eyeZ = feet[2];
        LinkedList<int[]> queue = new LinkedList<int[]>();
        Map<String, int[]> parents = new LinkedHashMap<String, int[]>();
        queue.add(new int[] {goalX, goalY, goalZ});
        parents.put(key(goalX, goalY, goalZ), new int[] {goalX, goalY, goalZ});
        int[][] order = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, -1, 0}};
        int[] found = null;
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 400) {
            int[] cell = queue.removeFirst();
            if (hasVisibleSupport(world, cell[0], cell[1], cell[2], eyeX, eyeY, eyeZ)) {
                found = cell;
                break;
            }
            for (int[] delta : order) {
                int x = cell[0] + delta[0];
                int y = cell[1] + delta[1];
                int z = cell[2] + delta[2];
                if (y < 0 || Math.abs(x - (int) Math.floor(feet[0])) > SEARCH_RADIUS
                        || Math.abs(z - (int) Math.floor(feet[2])) > SEARCH_RADIUS) {
                    continue;
                }
                String key = key(x, y, z);
                if (parents.containsKey(key)) {
                    continue;
                }
                if (!isAir(world, x, y, z) || isLadderBlockAt(world, x, y, z)) {
                    continue;
                }
                parents.put(key, cell);
                queue.addLast(new int[] {x, y, z});
            }
        }
        if (found == null) {
            return null;
        }
        List<int[]> cells = new ArrayList<int[]>();
        int[] current = found;
        while (current != null) {
            cells.add(current);
            int[] parent = parents.get(key(current[0], current[1], current[2]));
            if (parent == current || (parent != null && parent[0] == current[0]
                    && parent[1] == current[1] && parent[2] == current[2])) {
                current = null;
            } else {
                current = parent;
            }
            if (cells.size() > SEARCH_DEPTH) {
                return null;
            }
        }
        // place from the reachable end towards the landing cell
        List<Target> targets = new ArrayList<Target>();
        Set<String> pending = new HashSet<String>();
        for (int i = cells.size() - 1; i >= 0; i--) {
            int[] cell = cells.get(i);
            Target target = buildTarget(module, world, cell, pending, eyeX, eyeY, eyeZ);
            if (target == null) {
                return null;
            }
            pending.add(key(cell[0], cell[1], cell[2]));
            targets.add(target);
        }
        return targets;
    }

    private static Target buildTarget(Module module, Object world, int[] cell, Set<String> pending,
                                      double eyeX, double eyeY, double eyeZ) throws Exception {
        for (int face = 0; face < 6; face++) {
            int sx = cell[0] - FACING[face][0];
            int sy = cell[1] - FACING[face][1];
            int sz = cell[2] - FACING[face][2];
            boolean support = isSupport(world, sx, sy, sz) || pending.contains(key(sx, sy, sz));
            if (!support) {
                continue;
            }
            double[] hit = hitPoint(sx, sy, sz, face);
            double distance = Math.sqrt(sq(hit[0] - eyeX) + sq(hit[1] - eyeY) + sq(hit[2] - eyeZ));
            if (distance > REACH) {
                continue;
            }
            return new Target(sx, sy, sz, cell[0], cell[1], cell[2], face, hit[0], hit[1], hit[2], false);
        }
        return null;
    }

    private static boolean hasVisibleSupport(Object world, int x, int y, int z,
                                             double eyeX, double eyeY, double eyeZ) throws Exception {
        for (int face = 0; face < 6; face++) {
            int sx = x - FACING[face][0];
            int sy = y - FACING[face][1];
            int sz = z - FACING[face][2];
            if (!isSupport(world, sx, sy, sz)) {
                continue;
            }
            double[] hit = hitPoint(sx, sy, sz, face);
            double distance = Math.sqrt(sq(hit[0] - eyeX) + sq(hit[1] - eyeY) + sq(hit[2] - eyeZ));
            if (distance <= REACH) {
                return true;
            }
        }
        return false;
    }

    private static List<Target> ladderPlan(Object player, Object world, Sim sim,
                                           Prediction prediction) throws Exception {
        if (!prediction.landed && sim.y < 0.0D) {
            return null;
        }
        List<double[]> path = sim.positions;
        if (path.size() < 4) {
            return null;
        }
        for (int tick = Math.min(3, path.size() - 1); tick < path.size(); tick++) {
            double[] position = path.get(tick);
            int x = (int) Math.floor(position[0]);
            int z = (int) Math.floor(position[2]);
            int y = (int) Math.floor(position[1]);
            for (int dy = 0; dy <= 2; dy++) {
                int cellY = y + dy;
                if (!isAir(world, x, cellY, z)) {
                    continue;
                }
                for (int face = 0; face < 6; face++) {
                    if (face == UP || face == DOWN) {
                        continue;
                    }
                    int sx = x - FACING[face][0];
                    int sy = cellY - FACING[face][1];
                    int sz = z - FACING[face][2];
                    if (!isSupport(world, sx, sy, sz)) {
                        continue;
                    }
                    double eyeX = posX.getDouble(player);
                    double eyeY = posY.getDouble(player) + EYE_HEIGHT;
                    double eyeZ = posZ.getDouble(player);
                    double[] hit = hitPoint(sx, sy, sz, face);
                    double distance = Math.sqrt(sq(hit[0] - eyeX) + sq(hit[1] - eyeY) + sq(hit[2] - eyeZ));
                    if (distance > REACH) {
                        continue;
                    }
                    List<Target> targets = new ArrayList<Target>();
                    targets.add(new Target(sx, sy, sz, x, cellY, z, face, hit[0], hit[1], hit[2], true));
                    return targets;
                }
            }
        }
        return null;
    }

    // --------------------------------------------------------------- item scan

    private static int findBlockSlot(Module module, Object player) throws Exception {
        Object inv = inventory.get(player);
        if (toggle(module, SET_WHITELIST, false)) {
            int current = currentItem.getInt(inv);
            return isPlaceableBlock(getStackInSlot.invoke(inv, current)) ? current : -1;
        }
        int current = currentItem.getInt(inv);
        int fallback = -1;
        for (int slot = 0; slot < 9; slot++) {
            Object stack = getStackInSlot.invoke(inv, slot);
            if (!isPlaceableBlock(stack)) {
                continue;
            }
            String name = displayName(stack);
            if (isBlacklisted(name) || name.toLowerCase().contains("ladder")) {
                continue;
            }
            if (isPreferred(name)) {
                return slot;
            }
            if (slot == current) {
                return slot;
            }
            if (fallback < 0) {
                fallback = slot;
            }
        }
        return fallback >= 0 ? fallback : (isPlaceableBlock(getStackInSlot.invoke(inv, current)) ? current : -1);
    }

    private static int findLadderSlot(Object player) throws Exception {
        Object inv = inventory.get(player);
        for (int slot = 0; slot < 9; slot++) {
            Object stack = getStackInSlot.invoke(inv, slot);
            if (stack == null) {
                continue;
            }
            Object item = getItemOfStack.invoke(stack);
            if (item == null || !itemBlockClass.isInstance(item)) {
                continue;
            }
            Object block = getBlockOfItem.invoke(item);
            if (block != null && isLadder(block)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean isPlaceableBlock(Object stack) throws Exception {
        if (stack == null) {
            return false;
        }
        Object item = getItemOfStack.invoke(stack);
        if (item == null || !itemBlockClass.isInstance(item)) {
            return false;
        }
        Object block = getBlockOfItem.invoke(item);
        if (block == null || block == airBlock) {
            return false;
        }
        Object material = getMaterialOfBlock.invoke(block);
        return material != null && Boolean.TRUE.equals(isSolidMaterial.invoke(material));
    }

    private static String displayName(Object stack) {
        try {
            Object name = getDisplayName.invoke(stack);
            return name == null ? "" : name.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean isPreferred(String name) {
        String lower = name.toLowerCase();
        for (String preferred : PREFERRED_BLOCKS) {
            if (lower.contains(preferred.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBlacklisted(String name) {
        if (name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase();
        for (String blocked : DEFAULT_BLACKLIST) {
            if (lower.contains(blocked.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------- world query

    private static boolean isAir(Object world, int x, int y, int z) throws Exception {
        return Boolean.TRUE.equals(isAirBlock.invoke(world, blockPosCtor.newInstance(x, y, z)));
    }

    private static boolean isSupport(Object world, int x, int y, int z) throws Exception {
        if (isAir(world, x, y, z)) {
            return false;
        }
        Object state = getBlockState.invoke(world, blockPosCtor.newInstance(x, y, z));
        if (state == null) {
            return false;
        }
        Object block = getBlockOfState.invoke(state);
        if (block == null || block == airBlock) {
            return false;
        }
        Object material = getMaterialOfBlock.invoke(block);
        return material != null && Boolean.TRUE.equals(isSolidMaterial.invoke(material));
    }

    private static boolean isLadderBlockAt(Object world, int x, int y, int z) throws Exception {
        Object state = getBlockState.invoke(world, blockPosCtor.newInstance(x, y, z));
        if (state == null) {
            return false;
        }
        Object block = getBlockOfState.invoke(state);
        return block != null && isLadder(block);
    }

    private static boolean isLadder(Object block) throws Exception {
        Object name = getBlockName.invoke(block);
        return name != null && name.toString().toLowerCase().contains("ladder");
    }

    private static boolean isLadderAt(Object world, Object player) throws Exception {
        try {
            double x = posX.getDouble(player);
            double y = posY.getDouble(player);
            double z = posZ.getDouble(player);
            return isLadderBlockAt(world, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isSolid(Object world, int x, int y, int z) throws Exception {
        return isSupport(world, x, y, z);
    }

    private static double[] hitPoint(int sx, int sy, int sz, int face) {
        double x = sx + 0.5D;
        double y = sy + 0.5D;
        double z = sz + 0.5D;
        switch (face) {
            case UP:
                y = sy + 1.0D;
                break;
            case DOWN:
                y = sy;
                break;
            case NORTH:
                z = sz;
                break;
            case SOUTH:
                z = sz + 1.0D;
                break;
            case WEST:
                x = sx;
                break;
            case EAST:
                x = sx + 1.0D;
                break;
            default:
                break;
        }
        return new double[] {x, y, z};
    }

    private static double[] aim(double eyeX, double eyeY, double eyeZ, double tx, double ty, double tz) {
        double dx = tx - eyeX;
        double dy = ty - eyeY;
        double dz = tz - eyeZ;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90.0D;
        double pitch = -Math.toDegrees(Math.atan2(dy, horizontal));
        return new double[] {wrap(yaw), wrap(pitch)};
    }

    private static String key(int x, int y, int z) {
        return x + ":" + y + ":" + z;
    }

    // ------------------------------------------------------------ simulation

    private static final class Prediction {
        boolean landed;
        int tick;
        int blockY;
    }

    /**
     * Small 1.8.9 player simulation: gravity, friction, walk/sprint speed and
     * full-block collision.  Used to predict where the player will land, and to
     * give the planner the future feet positions.
     */
    private static final class Sim {
        double x;
        double y;
        double z;
        double mx;
        double my;
        double mz;
        boolean onGround;
        boolean sprinting;
        float yaw;
        int jumpTicks;
        final List<double[]> positions = new ArrayList<double[]>();

        Sim(Object player) throws Exception {
            x = posX.getDouble(player);
            y = posY.getDouble(player);
            z = posZ.getDouble(player);
            mx = motionX.getDouble(player);
            my = motionY.getDouble(player);
            mz = motionZ.getDouble(player);
            onGround = Clutch.onGround.getBoolean(player);
            yaw = rotationYaw.getFloat(player);
            positions.add(new double[] {x, y, z});
        }

        Prediction predict(Object world) throws Exception {
            Prediction prediction = new Prediction();
            for (int tick = 1; tick <= PREDICT_TICKS; tick++) {
                step(world, false, false, false);
                positions.add(new double[] {x, y, z});
                if (onGround) {
                    prediction.landed = true;
                    prediction.tick = tick;
                    prediction.blockY = (int) Math.floor(y) - 1;
                    return prediction;
                }
                if (y < -8.0D) {
                    prediction.landed = false;
                    prediction.tick = tick;
                    return prediction;
                }
            }
            prediction.landed = false;
            prediction.tick = PREDICT_TICKS;
            return prediction;
        }

        void step(Object world, boolean forward, boolean backward, boolean jump) throws Exception {
            if (jumpTicks > 0) {
                jumpTicks--;
            }
            double accel = onGround ? 0.1D : 0.02D;
            if (sprinting) {
                accel *= 1.3D;
            }
            double input = forward && !backward ? 1.0D : (!forward && backward ? -1.0D : 0.0D);
            if (input != 0.0D) {
                double radians = Math.toRadians(yaw);
                mx += input * -Math.sin(radians) * accel;
                mz += input * Math.cos(radians) * accel;
            }
            if (jump && onGround) {
                my = 0.42D;
                onGround = false;
            }
            my = (my - 0.08D) * 0.98D;
            double friction = onGround ? 0.546D : 0.91D;
            mx *= friction;
            mz *= friction;
            if (Math.abs(mx) < 0.005D) {
                mx = 0.0D;
            }
            if (Math.abs(mz) < 0.005D) {
                mz = 0.0D;
            }
            onGround = false;
            y += my;
            if (collides(world, x, y, z)) {
                y -= my;
                my = 0.0D;
                if (my <= 0.0D) {
                    onGround = true;
                }
            }
            x += mx;
            if (collides(world, x, y, z)) {
                x -= mx;
                mx = 0.0D;
            }
            z += mz;
            if (collides(world, x, y, z)) {
                z -= mz;
                mz = 0.0D;
            }
            if (onGround) {
                my = Math.max(my, 0.0D);
            }
        }

        private boolean collides(Object world, double px, double py, double pz) throws Exception {
            double minX = px - WIDTH / 2.0D;
            double maxX = px + WIDTH / 2.0D;
            double minY = py;
            double maxY = py + HEIGHT;
            double minZ = pz - WIDTH / 2.0D;
            double maxZ = pz + WIDTH / 2.0D;
            int fromX = (int) Math.floor(minX);
            int toX = (int) Math.floor(maxX);
            int fromY = (int) Math.floor(minY);
            int toY = (int) Math.floor(maxY);
            int fromZ = (int) Math.floor(minZ);
            int toZ = (int) Math.floor(maxZ);
            for (int bx = fromX; bx <= toX; bx++) {
                for (int by = fromY; by <= toY; by++) {
                    for (int bz = fromZ; bz <= toZ; bz++) {
                        if (!isSolid(world, bx, by, bz)) {
                            continue;
                        }
                        if (maxX > bx && minX < bx + 1.0D
                                && maxY > by && minY < by + 1.0D
                                && maxZ > bz && minZ < bz + 1.0D) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    private static final class Target {
        final int sx;
        final int sy;
        final int sz;
        final int px;
        final int py;
        final int pz;
        final int face;
        final double hx;
        final double hy;
        final double hz;
        final boolean ladder;

        Target(int sx, int sy, int sz, int px, int py, int pz, int face,
               double hx, double hy, double hz, boolean ladder) {
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.px = px;
            this.py = py;
            this.pz = pz;
            this.face = face;
            this.hx = hx;
            this.hy = hy;
            this.hz = hz;
            this.ladder = ladder;
        }
    }

    // ------------------------------------------------------------- settings

    private static double setting(Module module, String name, double fallback) {
        if (module == null) {
            return fallback;
        }
        for (Setting setting : module.settings) {
            if (setting instanceof SliderSetting && name.equalsIgnoreCase(setting.name)) {
                return ((SliderSetting) setting).value;
            }
        }
        return fallback;
    }

    private static boolean toggle(Module module, String name, boolean fallback) {
        if (module == null) {
            return fallback;
        }
        for (Setting setting : module.settings) {
            if (setting instanceof ButtonSetting && name.equalsIgnoreCase(setting.name)) {
                return ((ButtonSetting) setting).enabled;
            }
        }
        return fallback;
    }

    private static boolean debug(Module module) {
        return toggle(module, SET_DEBUG, false);
    }

    private static void log(String message) {
        System.out.println(message);
    }

    private static double wrap(double angle) {
        angle = angle % 360.0D;
        if (angle >= 180.0D) {
            angle -= 360.0D;
        }
        if (angle < -180.0D) {
            angle += 360.0D;
        }
        return angle;
    }

    private static double sq(double value) {
        return value * value;
    }

    // ------------------------------------------------------------- reflection

    private static boolean resolve() {
        if (resolved) {
            return available;
        }
        resolved = true;
        try {
            mcClass = Class.forName("net.minecraft.client.Minecraft");
            getMinecraft = method(mcClass, new String[] {"func_71410_x", "getMinecraft"});
            thePlayer = field(mcClass, "field_71439_g", "thePlayer");
            theWorld = field(mcClass, "field_71441_e", "theWorld");
            currentScreen = field(mcClass, "field_71462_r", "currentScreen");
            playerController = field(mcClass, "field_71442_b", "playerController");

            Class<?> entity = Class.forName("net.minecraft.entity.Entity");
            posX = field(entity, "field_70165_t", "posX");
            posY = field(entity, "field_70163_u", "posY");
            posZ = field(entity, "field_70161_v", "posZ");
            motionX = field(entity, "field_70159_w", "motionX");
            motionY = field(entity, "field_70181_x", "motionY");
            motionZ = field(entity, "field_70179_y", "motionZ");
            onGround = field(entity, "field_70122_E", "onGround");
            rotationYaw = field(entity, "field_70177_z", "rotationYaw");
            rotationPitch = field(entity, "field_70125_A", "rotationPitch");
            fallDistance = field(entity, "field_70143_R", "fallDistance");
            isInWater = field(entity, "field_70171_ac", "inWater");

            Class<?> living = Class.forName("net.minecraft.entity.EntityLivingBase");
            getHealth = method(living, new String[] {"func_110143_aJ", "getHealth"});

            Class<?> playerClass = Class.forName("net.minecraft.entity.player.EntityPlayer");
            inventory = field(playerClass, "field_71071_by", "inventory");
            moveForwardInput = field(Class.forName("net.minecraft.util.MovementInput"),
                    "field_78900_b", "moveForward");
            moveStrafeInput = field(Class.forName("net.minecraft.util.MovementInput"),
                    "field_78902_a", "moveStrafe");

            Class<?> inventoryClass = Class.forName("net.minecraft.entity.player.InventoryPlayer");
            currentItem = field(inventoryClass, "field_70461_c", "currentItem");
            getStackInSlot = method(inventoryClass, new String[] {"func_70301_a", "getStackInSlot"}, int.class);

            Class<?> itemStackClass = Class.forName("net.minecraft.item.ItemStack");
            getItemOfStack = method(itemStackClass, new String[] {"func_77973_b", "getItem"});
            getDisplayName = method(itemStackClass, new String[] {"func_82833_r", "getDisplayName"});
            itemBlockClass = Class.forName("net.minecraft.item.ItemBlock");
            getBlockOfItem = method(itemBlockClass, new String[] {"func_179223_d", "getBlock"});

            Class<?> worldClass = Class.forName("net.minecraft.world.World");
            isAirBlock = method(worldClass, new String[] {"func_175623_d", "isAirBlock"}, blockPos());
            getBlockState = method(worldClass, new String[] {"func_180495_p", "getBlockState"}, blockPos());

            Class<?> stateClass = Class.forName("net.minecraft.block.state.IBlockState");
            getBlockOfState = method(stateClass, new String[] {"func_177230_c", "getBlock"});

            Class<?> blockClass = Class.forName("net.minecraft.block.Block");
            getMaterialOfBlock = method(blockClass, new String[] {"func_149688_o", "getMaterial"});
            getBlockName = method(blockClass, new String[] {"func_149739_a", "getUnlocalizedName"});

            Class<?> materialClass = Class.forName("net.minecraft.block.material.Material");
            isSolidMaterial = method(materialClass, new String[] {"func_76218_k", "isSolid"});

            Class<?> blocksClass = Class.forName("net.minecraft.init.Blocks");
            airBlock = staticField(blocksClass, "field_150350_a", "air");

            Class<?> controllerClass = Class.forName("net.minecraft.client.multiplayer.PlayerControllerMP");
            rightClick = method(controllerClass, new String[] {"func_178890_a", "onPlayerRightClick"},
                    Class.forName("net.minecraft.client.entity.EntityPlayerSP"),
                    Class.forName("net.minecraft.client.multiplayer.WorldClient"),
                    itemStackClass, blockPos(), enumFacing(), vec3());

            available = true;
        } catch (Throwable t) {
            available = false;
            System.err.println("[Clutch] unavailable: " + t);
        }
        return available;
    }

    private static Class<?> blockPos() throws Exception {
        if (blockPosClass == null) {
            blockPosClass = Class.forName("net.minecraft.util.BlockPos");
            blockPosCtor = blockPosClass.getConstructor(int.class, int.class, int.class);
        }
        return blockPosClass;
    }

    private static Class<?> vec3() throws Exception {
        if (vec3Class == null) {
            vec3Class = Class.forName("net.minecraft.util.Vec3");
            vec3Ctor = vec3Class.getConstructor(double.class, double.class, double.class);
            initFace();
        }
        return vec3Class;
    }

    private static Class<?> enumFacing() throws Exception {
        initFace();
        return enumFacingClass;
    }

    private static void initFace() throws Exception {
        if (enumFacingClass != null) {
            return;
        }
        enumFacingClass = Class.forName("net.minecraft.util.EnumFacing");
        Object values = enumFacingClass.getMethod("values").invoke(null);
        int length = java.lang.reflect.Array.getLength(values);
        facings = new Object[length];
        for (int index = 0; index < length; index++) {
            facings[index] = java.lang.reflect.Array.get(values, index);
        }
    }

    private static Field field(Class<?> owner, String... names) throws Exception {
        for (String name : names) {
            for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
                try {
                    Field field = current.getDeclaredField(name);
                    field.setAccessible(true);
                    return field;
                } catch (NoSuchFieldException ignored) {
                    // try the next name or the superclass
                }
            }
        }
        throw new NoSuchFieldException(names.length > 0 ? names[0] : "field");
    }

    private static Object staticField(Class<?> owner, String... names) throws Exception {
        return field(owner, names).get(null);
    }

    private static Method method(Class<?> owner, String[] names, Class<?>... params) throws Exception {
        for (String name : names) {
            for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
                try {
                    Method method = current.getDeclaredMethod(name, params);
                    method.setAccessible(true);
                    return method;
                } catch (NoSuchMethodException ignored) {
                    // try the next name or the superclass
                }
            }
        }
        throw new NoSuchMethodException(names.length > 0 ? names[0] : "method");
    }
}
