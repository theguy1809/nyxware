package xyz.nyxware.client.clutch;

import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;

/** Block coordinate value object used by the clutch planner (reference BlockData). */
public final class BlockData {
    public final int x;
    public final int y;
    public final int z;

    public BlockData(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public BlockPos toPos() {
        return new BlockPos(this.x, this.y, this.z);
    }

    public BlockData offset(EnumFacing facing) {
        return this.add(facing.func_82601_c(), facing.func_96559_d(), facing.func_82599_e());
    }

    public BlockData add(int dx, int dy, int dz) {
        return new BlockData(this.x + dx, this.y + dy, this.z + dz);
    }

    public double distanceTo(BlockData other) {
        double dx = this.x - other.x;
        double dy = this.y - other.y;
        double dz = this.z - other.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof BlockData)) {
            return false;
        }
        BlockData other = (BlockData) o;
        return this.x == other.x && this.y == other.y && this.z == other.z;
    }

    @Override
    public int hashCode() {
        return (this.x * 73856093) ^ (this.y * 19349663) ^ (this.z * 83492791);
    }

    @Override
    public String toString() {
        return this.x + ", " + this.y + ", " + this.z;
    }
}
