package xyz.nyxware.client.clutch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Vector;
import net.minecraft.util.EnumFacing;

/**
 * Path search over the block placement graph. This is a direct port of reference's
 * ClutchSearchPlanner: from a support block it walks towards the destination
 * block, adding one placement target per step.
 */
public class ClutchSearchPlanner {
    private static EnumFacing[] directions;

    private final BlockPathSearchStrategy strategy;
    private int visitedNodeCount;
    private final Map<BlockData, Vector<PlacementTarget>> pathCache;
    private final java.util.HashSet<BlockData> active = new java.util.HashSet<BlockData>();
    private long elapsedNanos;

    public ClutchSearchPlanner(BlockPathSearchStrategy strategy) {
        this.strategy = strategy;
        this.pathCache = new HashMap<BlockData, Vector<PlacementTarget>>();
        if (directions == null) {
            directions = EnumFacing.values();
        }
    }

    public Vector<PlacementTarget> findPath(BlockData start, BlockData destination) {
        this.pathCache.clear();
        this.active.clear();
        this.visitedNodeCount = 0;
        long startNanos = System.nanoTime();
        Vector<PlacementTarget> result = this.findPathRecursive(start, destination, 0, new Vector<PlacementTarget>());
        this.elapsedNanos = System.nanoTime() - startNanos;
        return result;
    }

    public long getElapsedNanos() {
        return this.elapsedNanos;
    }

    public int getVisitedNodeCount() {
        return this.visitedNodeCount;
    }

    private Vector<PlacementTarget> findPathRecursive(BlockData current, BlockData destination, int depth,
                                                      Vector<PlacementTarget> currentPath) {
        ++this.visitedNodeCount;
        if (this.pathCache.containsKey(current)) {
            return this.pathCache.get(current);
        }
        if (depth > this.strategy.getMaxDepth()) {
            return null;
        }
        if (!this.active.add(current)) {
            return null;
        }
        try {
        int deltaX = destination.x - current.x;
        int deltaY = destination.y - current.y;
        int deltaZ = destination.z - current.z;
        int xDirection = deltaX > 0 ? 5 : (deltaX < 0 ? 4 : -1);
        int yDirection = deltaY > 0 ? 1 : (deltaY < 0 ? 0 : -1);
        int zDirection = deltaZ > 0 ? 3 : (deltaZ < 0 ? 2 : -1);

        ArrayList<PlacementTarget> candidates = new ArrayList<PlacementTarget>();
        int[] order = new int[] {xDirection, yDirection, zDirection};
        for (int directionIndex : order) {
            if (directionIndex == -1) {
                continue;
            }
            EnumFacing direction = directions[directionIndex];
            BlockData adjacent = current.offset(direction);
            if (!this.strategy.isValidBlock(adjacent)) {
                continue;
            }
            PlacementTarget target = new PlacementTarget(current, direction);
            target.depth = depth;
            candidates.add(target);
        }
        candidates.sort(new Comparator<PlacementTarget>() {
            @Override
            public int compare(PlacementTarget a, PlacementTarget b) {
                Vector<PlacementTarget> pa = new Vector<PlacementTarget>(currentPath);
                pa.add(a);
                Vector<PlacementTarget> pb = new Vector<PlacementTarget>(currentPath);
                pb.add(b);
                return Integer.compare(ClutchSearchPlanner.this.strategy.scorePath(pa, depth),
                        ClutchSearchPlanner.this.strategy.scorePath(pb, depth));
            }
        });

        Vector<PlacementTarget> bestPath = null;
        int bestScore = Integer.MAX_VALUE;
        for (PlacementTarget candidate : candidates) {
            BlockData nextBlock = candidate.supportBlock.offset(candidate.facing);
            if (!this.strategy.canVisit(nextBlock)) {
                continue;
            }
            Vector<PlacementTarget> candidatePath = new Vector<PlacementTarget>(currentPath);
            candidatePath.add(candidate);
            if (nextBlock.equals(destination)) {
                bestPath = candidatePath;
                break;
            }
            Vector<PlacementTarget> recursivePath = this.findPathRecursive(nextBlock, destination, depth + 1, candidatePath);
            if (recursivePath != null && !recursivePath.isEmpty()) {
                candidatePath = new Vector<PlacementTarget>(recursivePath);
            }
            if (candidatePath.isEmpty()) {
                break;
            }
            int score = this.strategy.scorePath(candidatePath, depth);
            if (bestPath == null || score < bestScore) {
                bestPath = candidatePath;
                bestScore = score;
            }
        }
        this.pathCache.put(current, bestPath);
        return bestPath;
        } finally {
            this.active.remove(current);
        }
    }
}
