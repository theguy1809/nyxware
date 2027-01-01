package xyz.nyxware.client.clutch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Vector;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

/**
 * Ladder rescue planner, adapted from reference's ClutchLadderPlanner. It simulates
 * the fall, looks for a ladder cell the player sweeps through, builds the
 * support chain if needed and checks that the ladder can be placed in time.
 */
public final class ClutchLadderPlanner {
    private static final int MAX_SIMULATION_TICKS = 20;
    private static final int MAX_EXTENSION_BLOCKS = 6;
    private static final int MAX_REACHABLE_SUPPORTS = 12;
    private static final double CATCH_CELL_INSET = 0.02;
    private static final double CATCH_CANDIDATE_RADIUS = 0.67;
    private static final EnumFacing[] HORIZONTAL = {
            EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST
    };

    private final World world;
    private final EntityPlayerSP player;
    private final float forward;
    private final float strafe;
    private final boolean jump;
    private final boolean sneak;
    private final boolean sprint;
    private final Set<BlockData> placedBlocks;
    private final double reach;
    private List<Point> trajectory = new ArrayList<Point>();

    public ClutchLadderPlanner(World world, EntityPlayerSP player, float forward, float strafe,
                               boolean jump, boolean sneak, boolean sprint,
                               Set<BlockData> placedBlocks, double reach) {
        this.world = world;
        this.player = player;
        this.forward = forward;
        this.strafe = strafe;
        this.jump = jump;
        this.sneak = sneak;
        this.sprint = sprint;
        this.placedBlocks = placedBlocks;
        this.reach = reach;
    }

    private static final class Point {
        int tick;
        double x;
        double y;
        double z;
        double motionY;
        float yaw;
        float pitch;
        boolean onGround;
        double minX;
        double minY;
        double minZ;
        double maxX;
        double maxY;
        double maxZ;
    }

    private List<Point> simulateTrajectory() {
        ClutchSim.State state = ClutchSim.capture(this.player);
        List<Point> points = new ArrayList<Point>();
        for (int tick = 0; tick <= MAX_SIMULATION_TICKS; ++tick) {
            Point p = new Point();
            p.tick = tick;
            p.x = state.x;
            p.y = state.y;
            p.z = state.z;
            p.motionY = state.motionY;
            p.yaw = state.yaw;
            p.pitch = state.pitch;
            p.onGround = state.onGround;
            p.minX = state.x - 0.3;
            p.maxX = state.x + 0.3;
            p.minY = state.y;
            p.maxY = state.y + 1.8;
            p.minZ = state.z - 0.3;
            p.maxZ = state.z + 0.3;
            points.add(p);
            if (tick > 0 && state.onGround) {
                break;
            }
            if (state.y <= 0.0) {
                break;
            }
            ClutchSim.tick(this.world, state, this.forward, this.strafe, this.jump, this.sneak, this.sprint);
        }
        return points;
    }

    public Vector<PlacementTarget> findPlan() {
        this.trajectory = this.simulateTrajectory();
        if (this.trajectory.size() < 2) {
            return null;
        }
        Vector<PlacementTarget> best = null;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < this.trajectory.size(); ++i) {
            Point p = this.trajectory.get(i);
            if (p.onGround) {
                break;
            }
            int baseX = MathHelper.func_76128_c(p.x);
            int baseZ = MathHelper.func_76128_c(p.z);
            for (int dy = -1; dy <= 0; ++dy) {
                int ladderY = MathHelper.func_76128_c(p.y) + dy;
                if (ladderY <= 0) {
                    continue;
                }
                for (int dx = -1; dx <= 1; ++dx) {
                    for (int dz = -1; dz <= 1; ++dz) {
                        BlockData ladder = new BlockData(baseX + dx, ladderY, baseZ + dz);
                        if (this.placedBlocks.contains(ladder)
                                || !ClutchPlacementPathUtils.isReplaceable(this.world, ladder)
                                || !ClutchPlacementPathUtils.isPlacementSpaceClear(this.world, this.player, ladder)) {
                            continue;
                        }
                        double error = Math.hypot(p.x - (ladder.x + 0.5), p.z - (ladder.z + 0.5));
                        if (error > CATCH_CANDIDATE_RADIUS) {
                            continue;
                        }
                        for (EnumFacing facing : HORIZONTAL) {
                            BlockData support = ladder.offset(facing.func_176734_d());
                            Vector<PlacementTarget> targets = this.buildTargets(ladder, support, facing, i);
                            if (targets == null) {
                                continue;
                            }
                            int placeTick = this.findPlacementTick(targets, i);
                            if (placeTick < 0 || targets.size() > Math.max(1, i - placeTick + 1)) {
                                continue;
                            }
                            int catchTick = this.findCatchTick(ladder, ladderY, placeTick);
                            if (catchTick < 0) {
                                continue;
                            }
                            double score = error * 100.0 + catchTick * 4.0
                                    - (catchTick - placeTick) * 30.0 + targets.size() * 5.0;
                            if (score < bestScore) {
                                bestScore = score;
                                best = targets;
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    private Vector<PlacementTarget> buildTargets(BlockData ladder, BlockData support, EnumFacing facing,
                                                 int latestPlacementTick) {
        Vector<PlacementTarget> targets = new Vector<PlacementTarget>();
        if (!ClutchPlacementPathUtils.isReplaceable(this.world, ladder)) {
            return null;
        }
        if (ClutchPlacementPathUtils.isStableSupport(this.world, support)
                && !this.placedBlocks.contains(support)) {
            PlacementTarget ladderTarget = new PlacementTarget(support, facing);
            ladderTarget.ladderPlacement = true;
            targets.add(ladderTarget);
            return targets;
        }
        if (!ClutchPlacementPathUtils.isReplaceable(this.world, support)
                || !ClutchPlacementPathUtils.isPlacementSpaceClear(this.world, this.player, support)) {
            return null;
        }
        Vector<PlacementTarget> extension = this.findExtensionPath(support, latestPlacementTick);
        if (extension == null || extension.isEmpty()) {
            return null;
        }
        targets.addAll(extension);
        PlacementTarget ladderTarget = new PlacementTarget(support, facing);
        ladderTarget.ladderPlacement = true;
        targets.add(ladderTarget);
        return targets;
    }

    private Vector<PlacementTarget> findExtensionPath(BlockData anchor, int latestPlacementTick) {
        if (this.trajectory.isEmpty()) {
            return null;
        }
        final int maxDepth = Math.min(Math.max(0, latestPlacementTick - 2), MAX_EXTENSION_BLOCKS);
        if (maxDepth == 0) {
            return null;
        }
        Point start = this.trajectory.get(0);
        int px = MathHelper.func_76128_c(start.x);
        int py = MathHelper.func_76128_c(start.y);
        int pz = MathHelper.func_76128_c(start.z);
        List<BlockData> supports = new ArrayList<BlockData>();
        Set<BlockData> seen = new HashSet<BlockData>();
        for (int dy = -1; dy <= 3; ++dy) {
            for (int dx = -4; dx <= 4; ++dx) {
                for (int dz = -4; dz <= 4; ++dz) {
                    BlockData b = new BlockData(px + dx, py + dy, pz + dz);
                    if (!seen.add(b) || this.placedBlocks.contains(b)) {
                        continue;
                    }
                    if (ClutchPlacementPathUtils.isStableSupport(this.world, b)
                            && ClutchPlacementPathUtils.isPlacementSpaceClear(this.world, this.player, b.add(0, 1, 0))) {
                        supports.add(b);
                    }
                }
            }
        }
        Collections.sort(supports, new Comparator<BlockData>() {
            @Override
            public int compare(BlockData a, BlockData b) {
                return Double.compare(a.distanceTo(anchor), b.distanceTo(anchor));
            }
        });
        BlockPathSearchStrategy strategy = new BlockPathSearchStrategy() {
            @Override
            public int getMaxDepth() {
                return maxDepth;
            }

            @Override
            public boolean isValidBlock(BlockData block) {
                return ClutchPlacementPathUtils.isReplaceable(ClutchLadderPlanner.this.world, block);
            }

            @Override
            public boolean canVisit(BlockData block) {
                return ClutchPlacementPathUtils.isPlacementSpaceClear(
                        ClutchLadderPlanner.this.world, ClutchLadderPlanner.this.player, block)
                        && !ClutchLadderPlanner.this.placedBlocks.contains(block);
            }

            @Override
            public int scorePath(Vector<PlacementTarget> path, int depth) {
                return path.size() * 100 + depth;
            }
        };
        Vector<PlacementTarget> best = null;
        double bestScore = Double.MAX_VALUE;
        int checked = 0;
        for (BlockData block : supports) {
            if (checked++ >= MAX_REACHABLE_SUPPORTS) {
                break;
            }
            Vector<PlacementTarget> path = new ClutchSearchPlanner(strategy).findPath(block, anchor);
            if (path == null || path.isEmpty() || path.size() > maxDepth) {
                continue;
            }
            if (!path.lastElement().getPlacedBlock().equals(anchor)) {
                continue;
            }
            double score = path.size() * 100.0 + Math.abs(block.y - anchor.y) * 3.0;
            if (score < bestScore) {
                bestScore = score;
                best = path;
            }
        }
        return best;
    }

    private int findPlacementTick(Vector<PlacementTarget> targets, int latestTick) {
        double eyeHeight = this.player.func_70047_e();
        for (int ti = 0; ti <= latestTick && ti < this.trajectory.size(); ++ti) {
            Point q = this.trajectory.get(ti);
            Vec3 eye = new Vec3(q.x, q.y + eyeHeight, q.z);
            boolean ok = true;
            for (PlacementTarget target : targets) {
                if (!target.ladderPlacement) {
                    BlockData placed = target.getPlacedBlock();
                    boolean intersects = q.maxY > placed.y && q.minY < placed.y + 1.0
                            && q.maxX > placed.x && q.minX < placed.x + 1.0
                            && q.maxZ > placed.z && q.minZ < placed.z + 1.0;
                    if (intersects || !ClutchPlacementPathUtils.isPlacementSpaceClear(
                            this.world, this.player, placed)) {
                        ok = false;
                        break;
                    }
                }
                if (!ClutchPlacementPathUtils.isBlockFaceVisible(eye, this.world, target.supportBlock, target.facing)) {
                    ok = false;
                    break;
                }
                if (ClutchPlacementPathUtils.findBestPlacementHitPointWithinReach(
                        this.player, this.world, eye, target, q.yaw, q.pitch, this.reach) == null) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                return ti;
            }
        }
        return -1;
    }

    private int findCatchTick(BlockData ladder, int ladderY, int placeTick) {
        for (int j = placeTick; j < this.trajectory.size(); ++j) {
            Point q = this.trajectory.get(j);
            if (q.y < ladderY - 0.05) {
                break;
            }
            if (q.onGround) {
                break;
            }
            boolean overlapsY = q.maxY > ladderY && q.minY < ladderY + 1.0;
            boolean insideX = q.x >= ladder.x + CATCH_CELL_INSET && q.x <= ladder.x + 1.0 - CATCH_CELL_INSET;
            boolean insideZ = q.z >= ladder.z + CATCH_CELL_INSET && q.z <= ladder.z + 1.0 - CATCH_CELL_INSET;
            if (overlapsY && insideX && insideZ) {
                return j;
            }
        }
        return -1;
    }
}
