package xyz.nyxware.client.clutch;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;

/**
 * Small 1.8.9 falling simulation used by the clutch planner. It models gravity,
 * air drag, input acceleration and solid block collision like reference's
 * BlockPathPlanner / legacy movement controller.
 */
public final class ClutchSim {
    private ClutchSim() {
    }

    public static final class State {
        public double x;
        public double y;
        public double z;
        public double motionX;
        public double motionY;
        public double motionZ;
        public float yaw;
        public float pitch;
        public boolean onGround;
    }

    public static State capture(EntityPlayerSP player) {
        State s = new State();
        s.x = player.field_70165_t;
        s.y = player.field_70163_u;
        s.z = player.field_70161_v;
        s.motionX = player.field_70159_w;
        s.motionY = player.field_70181_x;
        s.motionZ = player.field_70179_y;
        s.yaw = player.field_70177_z;
        s.pitch = player.field_70125_A;
        s.onGround = player.field_70122_E;
        return s;
    }

    private static boolean solid(World world, int x, int y, int z) {
        if (y < 0 || y > 255) {
            return false;
        }
        Block block = world.func_180495_p(new BlockPos(x, y, z)).func_177230_c();
        Material material = block.func_149688_o();
        if (!material.func_76220_a() || !material.func_76230_c()) {
            return false;
        }
        return !block.func_176200_f(world, new BlockPos(x, y, z));
    }

    private static double clipX(World world, double x, double y, double z, double dx) {
        if (dx == 0.0) {
            return 0.0;
        }
        int minY = MathHelper.func_76128_c(y + 1.0E-7);
        int maxY = MathHelper.func_76128_c(y + 1.8 - 1.0E-7);
        int minZ = MathHelper.func_76128_c(z - 0.3 + 1.0E-7);
        int maxZ = MathHelper.func_76128_c(z + 0.3 - 1.0E-7);
        if (dx > 0.0) {
            int startX = MathHelper.func_76128_c(x + 0.3 + 1.0E-7);
            int endX = MathHelper.func_76128_c(x + 0.3 + dx);
            for (int bx = startX; bx <= endX; ++bx) {
                for (int by = minY; by <= maxY; ++by) {
                    for (int bz = minZ; bz <= maxZ; ++bz) {
                        if (solid(world, bx, by, bz)) {
                            return Math.min(dx, bx - 0.3 - x);
                        }
                    }
                }
            }
        } else {
            int startX = MathHelper.func_76128_c(x - 0.3 - 1.0E-7);
            int endX = MathHelper.func_76128_c(x - 0.3 + dx);
            for (int bx = startX; bx >= endX; --bx) {
                for (int by = minY; by <= maxY; ++by) {
                    for (int bz = minZ; bz <= maxZ; ++bz) {
                        if (solid(world, bx, by, bz)) {
                            return Math.max(dx, bx + 1.0 + 0.3 - x);
                        }
                    }
                }
            }
        }
        return dx;
    }

    private static double clipY(World world, double x, double y, double z, double dy) {
        if (dy == 0.0) {
            return 0.0;
        }
        int minX = MathHelper.func_76128_c(x - 0.3 + 1.0E-7);
        int maxX = MathHelper.func_76128_c(x + 0.3 - 1.0E-7);
        int minZ = MathHelper.func_76128_c(z - 0.3 + 1.0E-7);
        int maxZ = MathHelper.func_76128_c(z + 0.3 - 1.0E-7);
        if (dy > 0.0) {
            int startY = (int) Math.floor(y + 1.8 + 1.0E-7);
            int endY = (int) Math.floor(y + 1.8 + dy);
            for (int by = startY; by <= endY; ++by) {
                for (int bx = minX; bx <= maxX; ++bx) {
                    for (int bz = minZ; bz <= maxZ; ++bz) {
                        if (solid(world, bx, by, bz)) {
                            return Math.min(dy, by - 1.8 - y);
                        }
                    }
                }
            }
        } else {
            int startY = (int) Math.floor(y - 1.0E-7);
            int endY = (int) Math.floor(y + dy);
            for (int by = startY; by >= endY; --by) {
                for (int bx = minX; bx <= maxX; ++bx) {
                    for (int bz = minZ; bz <= maxZ; ++bz) {
                        if (solid(world, bx, by, bz)) {
                            return Math.max(dy, by + 1.0 - y);
                        }
                    }
                }
            }
        }
        return dy;
    }

    private static double clipZ(World world, double x, double y, double z, double dz) {
        if (dz == 0.0) {
            return 0.0;
        }
        int minY = MathHelper.func_76128_c(y + 1.0E-7);
        int maxY = MathHelper.func_76128_c(y + 1.8 - 1.0E-7);
        int minX = MathHelper.func_76128_c(x - 0.3 + 1.0E-7);
        int maxX = MathHelper.func_76128_c(x + 0.3 - 1.0E-7);
        if (dz > 0.0) {
            int startZ = MathHelper.func_76128_c(z + 0.3 + 1.0E-7);
            int endZ = MathHelper.func_76128_c(z + 0.3 + dz);
            for (int bz = startZ; bz <= endZ; ++bz) {
                for (int bx = minX; bx <= maxX; ++bx) {
                    for (int by = minY; by <= maxY; ++by) {
                        if (solid(world, bx, by, bz)) {
                            return Math.min(dz, bz - 0.3 - z);
                        }
                    }
                }
            }
        } else {
            int startZ = MathHelper.func_76128_c(z - 0.3 - 1.0E-7);
            int endZ = MathHelper.func_76128_c(z - 0.3 + dz);
            for (int bz = startZ; bz >= endZ; --bz) {
                for (int bx = minX; bx <= maxX; ++bx) {
                    for (int by = minY; by <= maxY; ++by) {
                        if (solid(world, bx, by, bz)) {
                            return Math.max(dz, bz + 1.0 + 0.3 - z);
                        }
                    }
                }
            }
        }
        return dz;
    }

    private static void moveFlying(State s, float strafe, float forward, float acceleration) {
        float lengthSq = strafe * strafe + forward * forward;
        if (lengthSq < 1.0E-4f) {
            return;
        }
        float length = MathHelper.func_76133_a(lengthSq);
        if (length < 1.0f) {
            length = 1.0f;
        }
        strafe = strafe / length;
        forward = forward / length;
        strafe *= acceleration;
        forward *= acceleration;
        float sin = MathHelper.func_76126_a(s.yaw * (float) Math.PI / 180.0f);
        float cos = MathHelper.func_76134_b(s.yaw * (float) Math.PI / 180.0f);
        s.motionX += (strafe * cos - forward * sin);
        s.motionZ += (forward * cos + strafe * sin);
    }

    public static void tick(World world, State s, float forwardInput, float strafeInput,
                            boolean jump, boolean sneak, boolean sprint) {
        float forward = forwardInput;
        float strafe = strafeInput;
        if (sneak) {
            forward *= 0.3f;
            strafe *= 0.3f;
        }
        float friction = s.onGround ? 0.6f * 0.91f : 0.91f;
        float acceleration = s.onGround
                ? 0.1f * (0.16277136f / (friction * friction * friction))
                : (sprint ? 0.026f : 0.02f);
        moveFlying(s, strafe, forward, acceleration);
        if (jump && s.onGround) {
            s.motionY = 0.42;
            if (sprint) {
                float sin = MathHelper.func_76126_a(s.yaw * (float) Math.PI / 180.0f);
                float cos = MathHelper.func_76134_b(s.yaw * (float) Math.PI / 180.0f);
                s.motionX -= sin * 0.2f;
                s.motionZ += cos * 0.2f;
            }
            s.onGround = false;
        }
        s.motionY -= 0.08;
        double dx = clipX(world, s.x, s.y, s.z, s.motionX);
        s.x += dx;
        double dy = clipY(world, s.x, s.y, s.z, s.motionY);
        s.y += dy;
        double dz = clipZ(world, s.x, s.y, s.z, s.motionZ);
        s.z += dz;
        if (Math.abs(dx - s.motionX) > 1.0E-9) {
            s.motionX = 0.0;
        }
        if (Math.abs(dz - s.motionZ) > 1.0E-9) {
            s.motionZ = 0.0;
        }
        if (Math.abs(dy - s.motionY) > 1.0E-9) {
            if (s.motionY < 0.0) {
                s.onGround = true;
            }
            s.motionY = 0.0;
        } else if (s.motionY <= 0.0) {
            s.onGround = false;
        }
        if (Math.abs(s.motionX) < 0.003) {
            s.motionX = 0.0;
        }
        if (Math.abs(s.motionZ) < 0.003) {
            s.motionZ = 0.0;
        }
        s.motionY *= 0.98;
        s.motionX *= friction;
        s.motionZ *= friction;
    }
}
