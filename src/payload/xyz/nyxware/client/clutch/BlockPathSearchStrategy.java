package xyz.nyxware.client.clutch;

import java.util.Vector;

/** Search rules for the clutch placement planner (reference BlockPathSearchStrategy). */
public interface BlockPathSearchStrategy {
    int getMaxDepth();

    boolean isValidBlock(BlockData block);

    boolean canVisit(BlockData block);

    int scorePath(Vector<PlacementTarget> path, int depth);
}
