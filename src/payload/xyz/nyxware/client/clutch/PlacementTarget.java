package xyz.nyxware.client.clutch;

import net.minecraft.util.EnumFacing;
import net.minecraft.util.Vec3;

/** One block placement in a clutch path (reference PlacementTarget). */
public final class PlacementTarget {
    public final BlockData supportBlock;
    public final EnumFacing facing;
    public final boolean offsetFromSupport;
    public int depth;
    public Vec3 hitPoint;
    public boolean ladderPlacement;

    public PlacementTarget(BlockData supportBlock, EnumFacing facing) {
        this(supportBlock, facing, true);
    }

    public PlacementTarget(BlockData supportBlock, EnumFacing facing, boolean offsetFromSupport) {
        this.supportBlock = supportBlock;
        this.facing = facing;
        this.offsetFromSupport = offsetFromSupport;
    }

    public BlockData getPlacedBlock() {
        if (this.offsetFromSupport && this.facing != null) {
            return this.supportBlock.offset(this.facing);
        }
        return this.supportBlock;
    }
}
