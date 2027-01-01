package xyz.nyxware.client.clutch;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

/**
 * Helpers for clutch placement checks, adapted from reference's ClutchPlacementPathUtils
 * to direct 1.8.9 Minecraft calls.
 */
public final class ClutchPlacementPathUtils {
    /** Interactive blocks that must never be used as clutch placement support (reference ItemLimitData). */
    private static final Set<Integer> BLACKLISTED_IDS = new HashSet<Integer>();

    static {
        int[] ids = {
                23, 54, 61, 62, 58, 63, 64, 68, 65, 26, 69, 77, 96, 84, 107, 146, 151, 178, 154,
                130, 116, 25, 323, 324, 330, 331, 184, 185, 186, 187, 193, 194, 195, 196, 197,
                110, 120, 113, 137, 138, 140, 144, 145, 149, 150
        };
        for (int id : ids) {
            BLACKLISTED_IDS.add(id);
        }
    }

    private ClutchPlacementPathUtils() {
    }

    public static Block blockAt(World world, BlockData data) {
        return world.func_180495_p(data.toPos()).func_177230_c();
    }

    public static boolean isReplaceable(World world, BlockPos pos) {
        Block block = world.func_180495_p(pos).func_177230_c();
        return block.func_149688_o() == Material.field_151579_a || block.func_176200_f(world, pos);
    }

    public static boolean isReplaceable(World world, BlockData data) {
        return isReplaceable(world, data.toPos());
    }

    public static boolean isBlacklistedPlacementBlock(Block block) {
        return BLACKLISTED_IDS.contains(Block.func_149682_b(block));
    }

    public static boolean isLiquid(Block block) {
        return block.func_149688_o().func_76224_d();
    }

    /** Solid block: material is solid and blocks movement (BlockUtil.b in the reference). */
    public static boolean isSolidBlock(Block block) {
        Material material = block.func_149688_o();
        return material.func_76220_a() && material.func_76230_c();
    }

    /** True when the block is solid and safe to place against. */
    public static boolean isStableSupport(World world, BlockData data) {
        Block block = blockAt(world, data);
        if (isBlacklistedPlacementBlock(block) || !isSolidBlock(block)) {
            return false;
        }
        if (block.func_176200_f(world, data.toPos())) {
            return false;
        }
        return block.func_180646_a(world, data.toPos()) != null;
    }

    /** Collision bounds of a block in world coordinates, or a full cube. */
    public static AxisAlignedBB blockBounds(World world, BlockData data) {
        BlockPos pos = data.toPos();
        AxisAlignedBB box = world.func_180495_p(pos).func_177230_c().func_180646_a(world, pos);
        if (box == null) {
            box = new AxisAlignedBB(data.x, data.y, data.z, data.x + 1, data.y + 1, data.z + 1);
        }
        return box;
    }

    /** True when the block cell is replaceable and no player box is inside it. */
    public static boolean isPlacementSpaceClear(World world, EntityPlayerSP player, BlockData data) {
        BlockPos pos = data.toPos();
        if (!isReplaceable(world, data)) {
            return false;
        }
        if (isBlacklistedPlacementBlock(world.func_180495_p(pos).func_177230_c())) {
            return false;
        }
        AxisAlignedBB cell = new AxisAlignedBB(data.x, data.y, data.z, data.x + 1, data.y + 1, data.z + 1);
        if (player != null) {
            AxisAlignedBB box = player.func_174813_aQ();
            if (box != null && box.func_72326_a(cell)) {
                return false;
            }
        }
        return true;
    }

    /** True when the eye can see the given face of the block (reference isBlockFaceVisible). */
    public static boolean isBlockFaceVisible(Vec3 eye, World world, BlockData data, EnumFacing facing) {
        if (facing == null) {
            return true;
        }
        AxisAlignedBB bounds = blockBounds(world, data);
        double eyeX = eye.field_72450_a;
        double eyeY = eye.field_72448_b;
        double eyeZ = eye.field_72449_c;
        switch (facing) {
            case UP:
                return eyeY > bounds.field_72337_e;
            case DOWN:
                return bounds.field_72338_b > eyeY;
            case NORTH:
                return bounds.field_72339_c > eyeZ;
            case SOUTH:
                return eyeZ > bounds.field_72334_f;
            case WEST:
                return bounds.field_72340_a > eyeX;
            case EAST:
                return eyeX > bounds.field_72336_d;
            default:
                return false;
        }
    }

    private static Vec3[] createFaceCorners(int facingIndex, double minX, double minY, double minZ,
                                            double maxX, double maxY, double maxZ) {
        switch (facingIndex) {
            case 0:
                return new Vec3[] {new Vec3(minX, minY, minZ), new Vec3(minX, minY, maxZ),
                        new Vec3(maxX, minY, maxZ), new Vec3(maxX, minY, minZ)};
            case 1:
                return new Vec3[] {new Vec3(minX, maxY, minZ), new Vec3(maxX, maxY, minZ),
                        new Vec3(maxX, maxY, maxZ), new Vec3(minX, maxY, maxZ)};
            case 2:
                return new Vec3[] {new Vec3(minX, minY, minZ), new Vec3(maxX, minY, minZ),
                        new Vec3(maxX, maxY, minZ), new Vec3(minX, maxY, minZ)};
            case 3:
                return new Vec3[] {new Vec3(minX, minY, maxZ), new Vec3(maxX, minY, maxZ),
                        new Vec3(maxX, maxY, maxZ), new Vec3(minX, maxY, maxZ)};
            case 4:
                return new Vec3[] {new Vec3(minX, minY, minZ), new Vec3(minX, minY, maxZ),
                        new Vec3(minX, maxY, maxZ), new Vec3(minX, maxY, minZ)};
            case 5:
                return new Vec3[] {new Vec3(maxX, minY, minZ), new Vec3(maxX, minY, maxZ),
                        new Vec3(maxX, maxY, maxZ), new Vec3(maxX, maxY, minZ)};
            default:
                return new Vec3[0];
        }
    }

    private static boolean isExpectedBlockHit(MovingObjectPosition hit, BlockData block, EnumFacing facing) {
        if (hit == null || hit.field_72313_a != MovingObjectPosition.MovingObjectType.BLOCK) {
            return false;
        }
        if (hit.field_178784_b != facing) {
            return false;
        }
        BlockPos pos = hit.func_178782_a();
        return pos != null && pos.func_177958_n() == block.x && pos.func_177956_o() == block.y
                && pos.func_177952_p() == block.z;
    }

    public static Vec3 findBestPlacementHitPointWithinReach(EntityPlayerSP player, World world, Vec3 eye,
                                                            PlacementTarget target, float yaw, float pitch,
                                                            double maximumDistance) {
        return findClosestPlacementHitPoint(world, eye, target, yaw, pitch, maximumDistance);
    }

    private static Vec3 findClosestPlacementHitPoint(World world, Vec3 eye, PlacementTarget target,
                                                     float yaw, float pitch, double maximumDistance) {
        BlockData support = target.supportBlock;
        EnumFacing facing = target.facing;
        AxisAlignedBB bounds = blockBounds(world, support);
        if (facing == null) {
            return new Vec3((bounds.field_72340_a + bounds.field_72336_d) / 2.0,
                    (bounds.field_72338_b + bounds.field_72337_e) / 2.0,
                    (bounds.field_72339_c + bounds.field_72334_f) / 2.0);
        }
        bounds = bounds.func_72314_b(-0.002, -0.002, -0.002);
        double distanceLimit = maximumDistance + 1.0E-4;
        double dx = Math.max(0.0, Math.max(bounds.field_72340_a - eye.field_72450_a, eye.field_72450_a - bounds.field_72336_d));
        double dy = Math.max(0.0, Math.max(bounds.field_72338_b - eye.field_72448_b, eye.field_72448_b - bounds.field_72337_e));
        double dz = Math.max(0.0, Math.max(bounds.field_72339_c - eye.field_72449_c, eye.field_72449_c - bounds.field_72334_f));
        if (dx * dx + dy * dy + dz * dz > distanceLimit * distanceLimit) {
            return null;
        }
        double directionX = facing.func_82601_c();
        double directionY = facing.func_96559_d();
        double directionZ = facing.func_82599_e();
        double width = bounds.field_72336_d - bounds.field_72340_a;
        double height = bounds.field_72337_e - bounds.field_72338_b;
        double depth = bounds.field_72334_f - bounds.field_72339_c;
        double bestRotationDistance = Double.MAX_VALUE;
        Vec3 bestHit = null;
        for (int horizontalInset = 0; horizontalInset <= 70; horizontalInset += 10) {
            double horizontalScale = 1.0 - horizontalInset / 100.0;
            double insetX = width / 2.0 * horizontalScale;
            double insetZ = depth / 2.0 * horizontalScale;
            double minX = bounds.field_72340_a + (directionX > 0.0 ? width : (directionX < 0.0 ? 0.0 : insetX));
            double minZ = bounds.field_72339_c + (directionZ > 0.0 ? depth : (directionZ < 0.0 ? 0.0 : insetZ));
            double maxX = bounds.field_72336_d - (directionX < 0.0 ? width : (directionX > 0.0 ? 0.0 : insetX));
            double maxZ = bounds.field_72334_f - (directionZ < 0.0 ? depth : (directionZ > 0.0 ? 0.0 : insetZ));
            for (int verticalInset = 0; verticalInset <= 70; verticalInset += 10) {
                double verticalScale = 1.0 - verticalInset / 100.0;
                double insetY = height / 2.0 * verticalScale;
                double minY = bounds.field_72338_b + (directionY > 0.0 ? height : (directionY < 0.0 ? 0.0 : insetY));
                double maxY = bounds.field_72337_e - (directionY < 0.0 ? height : (directionY > 0.0 ? 0.0 : insetY));
                Vec3[] corners = createFaceCorners(facing.func_176745_a(), minX, minY, minZ, maxX, maxY, maxZ);
                for (Vec3 corner : corners) {
                    if (eye.func_72438_d(corner) > maximumDistance + 1.0E-4) {
                        continue;
                    }
                    double rotationDistance = calculateRotationDistance(eye, corner, yaw, pitch);
                    if (rotationDistance >= bestRotationDistance) {
                        continue;
                    }
                    MovingObjectPosition hit = world.func_147447_a(eye, corner, false, true, false);
                    if (!isExpectedBlockHit(hit, support, facing)) {
                        continue;
                    }
                    bestRotationDistance = rotationDistance;
                    bestHit = corner;
                    if (bestRotationDistance < 1.0) {
                        return bestHit;
                    }
                }
            }
        }
        return bestHit;
    }

    public static float[] lookAt(Vec3 eye, Vec3 point) {
        double dx = point.field_72450_a - eye.field_72450_a;
        double dy = point.field_72448_b - eye.field_72448_b;
        double dz = point.field_72449_c - eye.field_72449_c;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.atan2(dz, dx) * 180.0 / Math.PI - 90.0);
        float pitch = (float) (-Math.atan2(dy, horizontal) * 180.0 / Math.PI);
        return new float[] {yaw, pitch};
    }

    public static float wrapAngle(float angle) {
        angle %= 360.0f;
        if (angle >= 180.0f) {
            angle -= 360.0f;
        }
        if (angle < -180.0f) {
            angle += 360.0f;
        }
        return angle;
    }

    public static float calculateRotationDistance(Vec3 eye, Vec3 point, float yaw, float pitch) {
        float[] target = lookAt(eye, point);
        float yawDelta = Math.abs(wrapAngle(target[0] - yaw));
        float pitchDelta = Math.abs(wrapAngle(target[1] - pitch));
        return (float) Math.sqrt(yawDelta * yawDelta + pitchDelta * pitchDelta);
    }
}
