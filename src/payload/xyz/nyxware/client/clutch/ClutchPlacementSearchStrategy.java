package xyz.nyxware.client.clutch;

import java.util.ArrayList;
import java.util.Set;
import java.util.Vector;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.world.World;
import net.minecraft.util.Vec3;
import xyz.nyxware.client.Clutch;

/** Search strategy that only walks through replaceable cells (reference ClutchPlacementSearchStrategy). */
public class ClutchPlacementSearchStrategy implements BlockPathSearchStrategy {
    private final int extraDepth;
    private final World world;
    private final EntityPlayerSP player;
    private final ArrayList<Vec3> candidatePositions;
    private final Set<BlockData> placedBlocks;
    private final int verticalDepth;
    private final int baseDepth;

    public ClutchPlacementSearchStrategy(int baseDepth, int verticalDepth, int extraDepth, World world,
                                         EntityPlayerSP player, ArrayList<Vec3> candidatePositions,
                                         Set<BlockData> placedBlocks) {
        this.baseDepth = baseDepth;
        this.verticalDepth = verticalDepth;
        this.extraDepth = extraDepth;
        this.world = world;
        this.player = player;
        this.candidatePositions = candidatePositions;
        this.placedBlocks = placedBlocks;
    }

    @Override
    public boolean isValidBlock(BlockData blockData) {
        return ClutchPlacementPathUtils.isReplaceable(this.world, blockData.toPos());
    }

    @Override
    public int scorePath(Vector<PlacementTarget> path, int depth) {
        return Clutch.scorePlacementPath(this.candidatePositions, this.world, path);
    }

    @Override
    public int getMaxDepth() {
        return this.baseDepth + this.verticalDepth + this.extraDepth;
    }

    @Override
    public boolean canVisit(BlockData blockData) {
        return ClutchPlacementPathUtils.isPlacementSpaceClear(this.world, this.player, blockData)
                && !this.placedBlocks.contains(blockData);
    }
}
