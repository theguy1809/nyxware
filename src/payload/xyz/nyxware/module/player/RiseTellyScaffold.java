package xyz.nyxware.module.player;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.BlockEndPortalFrame;
import net.minecraft.block.BlockGlass;
import net.minecraft.block.BlockStainedGlass;
import net.minecraft.block.BlockTNT;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C0DPacketCloseWindow;
import net.minecraft.network.play.client.C0EPacketClickWindow;
import net.minecraft.network.play.client.C16PacketClientStatus;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.Setting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.KeyUtils;
import xyz.nyxware.util.PlayerUtils;
import xyz.nyxware.util.RotationManager;

/** Rise Telly scaffold mode, ported from the legacy scaffold module. */
public final class RiseTellyScaffold {
    private static final Minecraft mc = Minecraft.func_71410_x();
    private static final int BLOCK_RESERVE = 5;
    private static final EnumFacing[] HORIZONTAL = new EnumFacing[]{EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST};
    private static final EnumFacing[] SUPPORT_DIRECTIONS = EnumFacing.values();
    private static final float[] PITCH_OFFSETS = new float[]{0.0f, 1.5f, -1.5f, 3.0f, -3.0f, 4.5f, -4.5f, 6.0f, -6.0f, -8.0f, -10.0f, -12.0f, -14.0f, -16.0f, -18.0f, -20.0f};
    private static final double[] FACE_VERTICAL = new double[]{0.5, 0.35, 0.65, 0.25, 0.75, 0.85, 0.15};
    private static final double[] FACE_HORIZONTAL = new double[]{0.5, 0.25, 0.75, 0.15, 0.85};
    private static final float[] YAW_OFFSETS = new float[]{180.0f, 135.0f, -135.0f, 90.0f, -90.0f, 45.0f, -45.0f, 0.0f};
    private static final int[][] GCD_OFFSETS = new int[][]{{0, 0}, {0, 1}, {0, -1}, {1, 0}, {-1, 0}};

    private final ScaffoldModule owner;
    private final List<Setting> settings = new ArrayList<Setting>();
    SliderSetting rotationSpeed;
    SliderSetting tellyRotationSpeed;
    SliderSetting blockRotationSpeed;
    SliderSetting jumpDelay;
    SliderSetting rayCast;
    ButtonSetting sameY;
    ButtonSetting movementCorrection;
    ButtonSetting safeWalk;
    ButtonSetting downwards;
    ButtonSetting blockBoost;
    ButtonSetting boostOnlyJump;
    ButtonSetting onlyRightClick;
    ButtonSetting disableOnFlag;
    ButtonSetting render;
    private final BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
    private final RiseScaffoldSearch.View view = new RiseScaffoldSearch.View() {
        @Override
        public int block(int x, int y, int z) {
            return RiseTellyScaffold.this.block(x, y, z);
        }
    };
    private final float[] quantized = new float[2];
    private final float[] probe = new float[2];
    private final float[] candidateYaws = new float[9];
    private EntityPlayerSP player;
    private World world;
    private volatile boolean active;
    private volatile int serverSlot = -1;
    private int groundTicks;
    private int airTicks;
    private int ticks;
    private int selectedJumpDelay;
    private int lastTick = Integer.MIN_VALUE;
    private int placementTicks;
    private volatile boolean pendingSetback;
    private int recoveryBlocks;
    private int stableYTicks;
    private double keptY;
    private float yaw;
    private float pitch;
    private boolean boostReady;
    private boolean hasAim;
    private boolean jumpInjected;
    private boolean diagonalPlacement;
    private boolean packetBusy;
    private BlockPos target;
    private BlockPos support;
    private EnumFacing face;
    private Vec3 aimPoint;

    RiseTellyScaffold(ScaffoldModule owner) {
        this.owner = owner;
    }

    void link() {
        this.rotationSpeed = this.add((SliderSetting) ModuleManager.setting(this.owner, "Rotation Speed"));
        this.tellyRotationSpeed = this.add((SliderSetting) ModuleManager.setting(this.owner, "Watchdog Telly Rotation Speed"));
        this.blockRotationSpeed = this.add((SliderSetting) ModuleManager.setting(this.owner, "Rotation Block Rotation Speed"));
        this.jumpDelay = this.add((SliderSetting) ModuleManager.setting(this.owner, "Watchdog Telly Jump Delay"));
        this.rayCast = this.add((SliderSetting) ModuleManager.setting(this.owner, "Ray Cast"));
        this.sameY = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Same Y"));
        this.movementCorrection = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Movement Correction"));
        this.safeWalk = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Safe Walk"));
        this.downwards = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Downwards (Press Sneak)"));
        this.blockBoost = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Rotation Block Boost"));
        this.boostOnlyJump = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Boost Only While Holding Jump"));
        this.onlyRightClick = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Telly Only on Right Click"));
        this.disableOnFlag = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Disable On Flag"));
        this.render = this.add((ButtonSetting) ModuleManager.setting(this.owner, "Render"));
    }

    private <T extends Setting> T add(T setting) {
        this.settings.add(setting);
        return setting;
    }

    void visible(boolean visible) {
        for (Setting setting : this.settings) {
            setting.visibility = () -> visible;
        }
    }

    void enable() {
        this.clear();
        if (!RiseTellyScaffold.ok()) {
            return;
        }
        this.player = RiseTellyScaffold.mc.field_71439_g;
        this.world = RiseTellyScaffold.mc.field_71441_e;
        this.keptY = Math.floor(this.player.field_70163_u);
        this.yaw = this.player.field_70177_z - 180.0f;
        this.pitch = 90.0f;
        this.quantized[0] = RotationManager.lastYaw;
        this.quantized[1] = RotationManager.lastPitch;
        this.groundTicks = this.player.field_70122_E ? (int) PlayerUtils.groundTicks : 0;
        this.airTicks = this.player.field_70122_E ? 0 : (int) PlayerUtils.airTicks;
        this.boostReady = this.blockBoost.isToggled();
        this.selectedJumpDelay = (int) this.jumpDelay.getInput();
    }

    void disable() {
        boolean restore = this.player != null && this.player == RiseTellyScaffold.mc.field_71439_g && this.world == RiseTellyScaffold.mc.field_71441_e;
        this.active = false;
        this.serverSlot = -1;
        if (restore && RiseTellyScaffold.mc.field_71442_b != null) {
            PlayerUtils.syncCurrentPlayItem();
        }
        this.clear();
    }

    void clear() {
        if (this.jumpInjected && this.player == RiseTellyScaffold.mc.field_71439_g && this.player != null) {
            this.player.field_71158_b.field_78901_c = false;
        }
        this.diagonalPlacement = false;
        this.pendingSetback = false;
        this.hasAim = false;
        this.active = false;
        this.jumpInjected = false;
        this.serverSlot = -1;
        this.player = null;
        this.world = null;
        this.stableYTicks = 0;
        this.recoveryBlocks = 0;
        this.placementTicks = 0;
        this.ticks = 0;
        this.airTicks = 0;
        this.groundTicks = 0;
        this.lastTick = Integer.MIN_VALUE;
        this.support = null;
        this.target = null;
        this.face = null;
        this.aimPoint = null;
        this.packetBusy = false;
    }

    private static boolean ok() {
        return RiseTellyScaffold.mc.field_71439_g != null && RiseTellyScaffold.mc.field_71441_e != null;
    }

    private boolean ready() {
        return ok() && RiseTellyScaffold.mc.field_71462_r == null && RiseTellyScaffold.mc.field_71415_G && !RiseTellyScaffold.mc.field_71442_b.func_178887_k();
    }

    private void updateTicks() {
        if (this.lastTick == this.player.field_70173_aa) {
            return;
        }
        this.lastTick = this.player.field_70173_aa;
        if (this.player.field_70122_E) {
            ++this.groundTicks;
            this.airTicks = 0;
        } else {
            this.groundTicks = 0;
            ++this.airTicks;
        }
        this.stableYTicks = this.player.field_70163_u % 1.0 == 0.0 ? ++this.stableYTicks : 0;
        if (this.pendingSetback) {
            this.pendingSetback = false;
            if (this.disableOnFlag.isToggled()) {
                this.recoveryBlocks = 10;
            }
        }
    }

    /** Called after the player input is computed. */
    void input() {
        if (!this.ready()) {
            return;
        }
        if (this.player != RiseTellyScaffold.mc.field_71439_g || this.world != RiseTellyScaffold.mc.field_71441_e) {
            this.enable();
        }
        this.updateTicks();
        float forward = this.rawForward();
        float strafe = this.rawStrafe();
        this.player.field_71158_b.field_78899_d = false;
        this.jumpInjected = false;
        boolean centerAir = this.block(MathHelper.func_76128_c(this.player.field_70165_t), (int) Math.floor(this.keptY) - 1,
                MathHelper.func_76128_c(this.player.field_70161_v)) == 0;
        if (this.telly() && this.player.field_70122_E && (!this.diagonalPlacement || !centerAir)
                && RiseTellyScaffold.enoughMovement(forward, strafe)
                && this.groundTicks >= this.selectedJumpDelay) {
            this.jumpInjected = !this.player.field_71158_b.field_78901_c;
            this.player.field_71158_b.field_78901_c = true;
        }
    }

    /** Rotates the movement input so that movement follows the server rotation. */
    void correctMovement() {
        if (!this.movementCorrection.isToggled() || !this.active() || !this.hasAim) {
            return;
        }
        float serverYaw = RotationManager.lastYaw;
        double delta = Math.toRadians(this.player.field_70177_z - serverYaw);
        float cos = (float) Math.cos(delta);
        float sin = (float) Math.sin(delta);
        float forward = this.player.field_71158_b.field_78900_b;
        float strafe = this.player.field_71158_b.field_78902_a;
        if (forward == 0.0f && strafe == 0.0f) {
            return;
        }
        this.player.field_71158_b.field_78900_b = forward * cos - strafe * sin;
        this.player.field_71158_b.field_78902_a = strafe * cos + forward * sin;
    }

    void update() {
        if (!this.ready()) {
            this.pause();
            return;
        }
        if (this.player != RiseTellyScaffold.mc.field_71439_g || this.world != RiseTellyScaffold.mc.field_71441_e) {
            this.enable();
        }
        this.updateTicks();
        this.serverSlot = ScaffoldModule.serverSlot(this.player.field_71071_by.field_70461_c);
        if (this.serverSlot < 0 || !RiseTellyScaffold.usable(this.player.field_71071_by.func_70301_a(this.serverSlot))) {
            this.pause();
            return;
        }
        this.active = true;
        boolean physicalJump = KeyUtils.isDown(RiseTellyScaffold.mc.field_71474_y.field_74314_A);
        boolean moving = this.hasMovementInput();
        if (moving && this.player.field_70163_u < this.keptY - 0.1) {
            this.keptY = MathHelper.func_76128_c(this.player.field_70163_u);
        }
        double offsetY = this.downwards.isToggled() && KeyUtils.isDown(RiseTellyScaffold.mc.field_71474_y.field_74311_E)
                && this.stableYTicks >= 6 && RiseTellyScaffold.axisAligned(this.player.field_70177_z) ? -1.0 : 0.0;
        Integer level = this.sameY.isToggled() && !physicalJump && moving
                ? Integer.valueOf((int) Math.floor(this.keptY + offsetY)) : null;
        boolean needed = physicalJump && !moving
                ? this.block(MathHelper.func_76128_c(this.player.field_70165_t), MathHelper.func_76128_c(this.player.field_70163_u - 1.0 + offsetY),
                MathHelper.func_76128_c(this.player.field_70161_v)) == 0
                : this.block(MathHelper.func_76128_c(this.player.field_70165_t), level != null ? (int) this.keptY - 1
                : MathHelper.func_76128_c(this.player.field_70163_u) - 1, MathHelper.func_76128_c(this.player.field_70161_v)) == 0;
        boolean telly = this.telly();
        boolean diagonal = telly && this.diagonalMotion();
        double offsetX = 0.0;
        double offsetZ = 0.0;
        if (!needed && diagonal && level != null && offsetY == 0.0 && !this.player.field_70122_E
                && this.player.field_70163_u >= (double) level.intValue() && this.player.field_70181_x <= 0.0) {
            double vx = this.player.field_70159_w;
            double vz = this.player.field_70179_y;
            double sx = vx > 1.0E-4 ? 0.3 : (vx < -1.0E-4 ? -0.3 : 0.0);
            double sz = vz > 1.0E-4 ? 0.3 : (vz < -1.0E-4 ? -0.3 : 0.0);
            int y = level - 1;
            if (this.block(MathHelper.func_76128_c(this.player.field_70165_t + vx), y, MathHelper.func_76128_c(this.player.field_70161_v + vz)) == 0) {
                needed = true;
                offsetX = vx;
                offsetZ = vz;
            } else if (this.block(MathHelper.func_76128_c(this.player.field_70165_t + vx + sx), y, MathHelper.func_76128_c(this.player.field_70161_v + vz + sz)) == 0) {
                needed = true;
                offsetX = vx + sx;
                offsetZ = vz + sz;
            } else if (this.block(MathHelper.func_76128_c(this.player.field_70165_t + vx * 1.91), y, MathHelper.func_76128_c(this.player.field_70161_v + vz * 1.91)) == 0) {
                needed = true;
                offsetX = vx * 1.91;
                offsetZ = vz * 1.91;
            } else if (this.block(MathHelper.func_76128_c(this.player.field_70165_t + vx + sx), y, MathHelper.func_76128_c(this.player.field_70161_v + vz)) == 0) {
                needed = true;
                offsetX = vx + sx;
                offsetZ = vz;
            } else if (this.block(MathHelper.func_76128_c(this.player.field_70165_t + vx), y, MathHelper.func_76128_c(this.player.field_70161_v + vz + sz)) == 0) {
                needed = true;
                offsetX = vx;
                offsetZ = vz + sz;
            }
        }
        this.diagonalPlacement = diagonal && needed;
        this.placementTicks = needed ? this.placementTicks + 1 : 0;
        RiseScaffoldSearch.Candidate found = RiseScaffoldSearch.find(this.view, this.player.field_70165_t, this.player.field_70163_u,
                this.player.field_70161_v, offsetX, offsetY, offsetZ, level);
        if (found == null) {
            this.hasAim = false;
            return;
        }
        this.target = new BlockPos(found.x(), found.y(), found.z());
        if (!this.selectFace()) {
            this.hasAim = false;
            return;
        }
        this.aimPoint = null;
        boolean targetVisible = this.rayCast.getInput() == 2.0 || this.selectVisibleFace();
        if (telly) {
            this.rotateTelly(this.diagonalPlacement, needed, targetVisible);
        } else {
            this.rotateNormal(needed);
        }
        this.hasAim = true;
        if (this.placementTicks > 0 && !this.packetBusy) {
            RiseTellyScaffold.mc.field_71460_t.func_78473_a(1.0f);
            MovingObjectPosition hit = RiseTellyScaffold.mc.field_71476_x;
            boolean matches = hit != null && hit.field_72307_f != null && this.support.equals(hit.func_178782_a())
                    && (this.rayCast.getInput() != 0.0 || hit.field_178784_b == this.face);
            if (this.rayCast.getInput() == 2.0 || matches) {
                ItemStack stack = this.player.field_71071_by.func_70301_a(this.serverSlot);
                if (stack != null && stack.field_77994_a > 0 && RiseTellyScaffold.mc.field_71442_b.func_178890_a(this.player,
                        RiseTellyScaffold.mc.field_71441_e, stack, this.support, this.face, this.placementPoint(hit))) {
                    this.player.func_71038_i();
                }
                this.placementTicks = 0;
            }
        }
        this.updateKeptY(physicalJump, moving);
    }

    private boolean diagonalMotion() {
        float rf = this.rawForward();
        float rs = this.rawStrafe();
        if (rf != 0.0f && rs != 0.0f) {
            return true;
        }
        if (rf != 0.0f || rs != 0.0f) {
            float angle = Math.abs(MathHelper.func_76142_g(this.movementYaw()) % 90.0f);
            if (angle >= 11.5f && angle <= 78.5f) {
                return true;
            }
        }
        double x = Math.abs(this.player.field_70159_w);
        double z = Math.abs(this.player.field_70179_y);
        double max = Math.max(x, z);
        double min = Math.min(x, z);
        return max > 0.05 && min > 0.015 && min >= max * 0.2;
    }

    private void updateKeptY(boolean physicalJump, boolean moving) {
        if (physicalJump) {
            AxisAlignedBB bounds = this.player.func_174813_aQ();
            int top = MathHelper.func_76128_c(this.player.field_70163_u) - 1;
            search:
            for (int y = top; y >= top - 1; --y) {
                for (int x = MathHelper.func_76128_c(bounds.field_72340_a + 0.001); x <= MathHelper.func_76128_c(bounds.field_72336_d - 0.001); ++x) {
                    for (int z = MathHelper.func_76128_c(bounds.field_72339_c + 0.001); z <= MathHelper.func_76128_c(bounds.field_72334_f - 0.001); ++z) {
                        if (this.block(x, y, z) == 0) {
                            continue;
                        }
                        this.keptY = y + 1;
                        break search;
                    }
                }
            }
        }
        if ((this.player.field_70163_u < this.keptY || this.player.field_70122_E) && !moving) {
            this.keptY = Math.floor(this.player.field_70163_u);
        }
        if (moving && this.player.field_70163_u < this.keptY - 0.1) {
            this.keptY = MathHelper.func_76128_c(this.player.field_70163_u);
        }
        if (this.groundTicks > 2 && Math.floor(this.player.field_70163_u) != this.keptY
                && !this.world.func_175623_d(this.scratch.func_181079_c(MathHelper.func_76128_c(this.player.field_70165_t),
                MathHelper.func_76128_c(this.player.field_70163_u - 1.0), MathHelper.func_76128_c(this.player.field_70161_v)))) {
            this.keptY = Math.floor(this.player.field_70163_u);
        }
    }

    private Vec3 placementPoint(MovingObjectPosition hit) {
        if (hit != null && hit.field_72307_f != null && this.support.equals(hit.func_178782_a()) && hit.field_178784_b == this.face) {
            return hit.field_72307_f;
        }
        double x = (double) this.support.func_177958_n() + Math.random();
        double y = (double) this.support.func_177956_o() + Math.random();
        double z = (double) this.support.func_177952_p() + Math.random();
        if (this.face.func_82601_c() != 0) {
            x = this.support.func_177958_n() + (this.face.func_82601_c() > 0 ? 1 : 0);
        } else if (this.face.func_96559_d() != 0) {
            y = this.support.func_177956_o() + (this.face.func_96559_d() > 0 ? 1 : 0);
        } else {
            z = this.support.func_177952_p() + (this.face.func_82599_e() > 0 ? 1 : 0);
        }
        return new Vec3(x, y, z);
    }

    private boolean telly() {
        return this.recoveryBlocks == 0 && (!this.onlyRightClick.isToggled()
                || KeyUtils.isDown(RiseTellyScaffold.mc.field_71474_y.field_74313_G));
    }

    private void rotateTelly(boolean diagonalPlacement, boolean needed, boolean targetVisible) {
        ++this.ticks;
        if (this.groundTicks == 1) {
            this.selectedJumpDelay = (int) this.jumpDelay.getInput();
            this.boostReady = this.blockBoost.isToggled();
        }
        boolean physicalJump = KeyUtils.isDown(RiseTellyScaffold.mc.field_71474_y.field_74314_A);
        boolean groundedMovement = this.player.field_70122_E && this.enoughMovement();
        boolean sprintTakeoff = !diagonalPlacement && this.movementCorrection.isToggled() && this.player.field_70122_E
                && (physicalJump || this.groundTicks >= this.selectedJumpDelay)
                && RiseTellyScaffold.mc.field_71474_y.field_74351_w.func_151470_d()
                && !RiseTellyScaffold.mc.field_71474_y.field_74368_y.func_151470_d();
        boolean strict = this.rayCast.getInput() == 0.0;
        float startYaw = this.yaw;
        float startPitch = this.pitch;
        float maxTurn = (float) this.tellyRotationSpeed.getInput();
        if (!sprintTakeoff && !diagonalPlacement && groundedMovement && this.groundTicks == this.selectedJumpDelay
                && this.selectedJumpDelay > 0) {
            this.yaw = this.hasRawMovementKeys() ? this.movementYaw() : MathHelper.func_76142_g(this.player.field_70177_z);
            this.pitch = 85.0f + (float) (Math.random() * 0.5);
            this.boostReady = true;
        } else if (sprintTakeoff || !diagonalPlacement && groundedMovement
                && (physicalJump || this.groundTicks <= 1 || this.ticks <= 3)) {
            this.yaw = this.hasRawMovementKeys() ? this.movementYaw() : MathHelper.func_76142_g(this.player.field_70177_z);
            this.pitch = (float) (85.0 + Math.random() * 0.1 + Math.random() * 0.5);
            this.boostReady = true;
        } else {
            boolean miss = !this.matches(this.quantized[0], this.quantized[1], strict);
            if (miss || !needed && (this.player.field_70122_E && !physicalJump || this.ticks <= 5)) {
                if (!needed && !targetVisible && this.airTicks == 1) {
                    this.yaw = this.hasRawMovementKeys() ? this.movementYaw() : MathHelper.func_76142_g(this.player.field_70177_z);
                    this.pitch = (float) (85.0 + Math.random() * 0.1 + Math.random() * 0.5);
                } else {
                    float oldYaw = this.yaw;
                    float oldPitch = this.pitch;
                    boolean canBoost = !(!this.boostReady || !this.blockBoost.isToggled()
                            || this.player.field_70122_E && !diagonalPlacement || !needed && !targetVisible
                            || this.boostOnlyJump.isToggled() && !physicalJump);
                    float refYaw = canBoost ? MathHelper.func_76142_g(this.movementYaw() + 180.0f)
                            : (float) ((double) this.yaw + Math.random() * 0.5);
                    this.aim(refYaw, (float) ((double) this.pitch + Math.random() * 0.5), strict);
                    float yawDelta = Math.abs(MathHelper.func_76142_g(this.yaw - oldYaw));
                    float pitchDelta = Math.abs(this.pitch - oldPitch);
                    float tellySpeed = (float) this.tellyRotationSpeed.getInput();
                    boolean boosted = canBoost && (yawDelta > tellySpeed || pitchDelta > tellySpeed);
                    maxTurn = boosted ? (float) this.blockRotationSpeed.getInput() : tellySpeed;
                    this.yaw = RiseRotationMath.approach(oldYaw, this.yaw, maxTurn);
                    this.pitch = RiseRotationMath.approach(oldPitch, this.pitch, maxTurn);
                    if (boosted) {
                        this.boostReady = false;
                    }
                }
            }
        }
        double speed = sprintTakeoff ? this.rotationSpeed.getMax() : this.rotationSpeed.getInput();
        RiseRotationMath.smooth(this.yaw, this.pitch, RotationManager.lastYaw, RotationManager.lastPitch,
                speed, this.player.field_70177_z, this.player.field_70125_A,
                RiseTellyScaffold.mc.field_71474_y.field_74341_c, this.quantized);
        if (!sprintTakeoff && needed && this.rayCast.getInput() != 2.0) {
            this.verifyQuantizedAim(startYaw, startPitch, maxTurn, speed, strict);
        }
    }

    private void rotateNormal(boolean needed) {
        float startYaw = this.yaw;
        float startPitch = this.pitch;
        boolean strict = this.rayCast.getInput() == 0.0;
        this.aim(this.yaw, this.pitch, strict);
        double speed = this.rotationSpeed.getInput();
        RiseRotationMath.smooth(this.yaw, this.pitch, RotationManager.lastYaw, RotationManager.lastPitch,
                speed, this.player.field_70177_z, this.player.field_70125_A,
                RiseTellyScaffold.mc.field_71474_y.field_74341_c, this.quantized);
        if (needed && this.rayCast.getInput() != 2.0) {
            this.verifyQuantizedAim(startYaw, startPitch, 180.0f, speed, strict);
        }
    }

    private void verifyQuantizedAim(float startYaw, float startPitch, float maxTurn, double smoothSpeed, boolean strict) {
        if (this.matches(this.quantized[0], this.quantized[1], strict)) {
            return;
        }
        Vec3 eyes = this.player.func_174824_e(1.0f);
        double reach = (double) RiseTellyScaffold.mc.field_71442_b.func_78757_d();
        double reachSq = reach * reach;
        double smoothLimit = smoothSpeed * 36.0 + 1.0;
        double step = RiseRotationMath.step(RiseTellyScaffold.mc.field_71474_y.field_74341_c);
        if (this.tryInteriorQuantized(eyes, reachSq, startYaw, startPitch, maxTurn,
                RotationManager.lastYaw, RotationManager.lastPitch, smoothLimit, step, strict)) {
            return;
        }
        if (!strict) {
            this.tryInteriorQuantized(eyes, reachSq, startYaw, startPitch, maxTurn,
                    RotationManager.lastYaw, RotationManager.lastPitch, smoothLimit, step, false);
        }
    }

    private boolean tryInteriorQuantized(Vec3 eyes, double reachSq, float startYaw, float startPitch, float maxTurn,
                                         float prevYaw, float prevPitch, double smoothLimit, double step, boolean strict) {
        for (double v : FACE_VERTICAL) {
            for (double h : FACE_HORIZONTAL) {
                Vec3 point = RiseTellyScaffold.facePoint(this.support, this.face, v, h);
                if (eyes.func_72436_e(point) > reachSq) {
                    continue;
                }
                double dx = point.field_72450_a - eyes.field_72450_a;
                double dy = point.field_72448_b - eyes.field_72448_b;
                double dz = point.field_72449_c - eyes.field_72449_c;
                float targetYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
                float targetPitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
                float cy = RiseRotationMath.approach(startYaw, targetYaw, maxTurn);
                float cp = RiseRotationMath.approach(startPitch, targetPitch, maxTurn);
                for (int[] offset : GCD_OFFSETS) {
                    RiseRotationMath.quantize(cy + (float) ((double) offset[0] * step), cp + (float) ((double) offset[1] * step),
                            this.player.field_70177_z, this.player.field_70125_A,
                            RiseTellyScaffold.mc.field_71474_y.field_74341_c, 0.5, this.probe);
                    if (Math.hypot(MathHelper.func_76142_g(this.probe[0] - prevYaw), this.probe[1] - prevPitch) > smoothLimit
                            || !this.matches(this.probe[0], this.probe[1], strict)) {
                        continue;
                    }
                    this.yaw = cy;
                    this.pitch = cp;
                    this.quantized[0] = this.probe[0];
                    this.quantized[1] = this.probe[1];
                    this.aimPoint = point;
                    return true;
                }
            }
        }
        return false;
    }

    private void aim(float previousYaw, float previousPitch, boolean strict) {
        float moveYaw = this.movementYaw();
        float backYaw = MathHelper.func_76142_g(moveYaw + 180.0f);
        Vec3 point = this.aimPoint != null ? this.aimPoint : this.faceCenter();
        Vec3 eyes = this.player.func_174824_e(1.0f);
        double dx = point.field_72450_a - eyes.field_72450_a;
        double dz = point.field_72449_c - eyes.field_72449_c;
        float directYaw = MathHelper.func_76142_g((float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f);
        float directPitch = MathHelper.func_76131_a((float) (-Math.toDegrees(Math.atan2(point.field_72448_b - eyes.field_72448_b, Math.sqrt(dx * dx + dz * dz)))), -89.9f, 89.9f);
        for (int i = 0; i < YAW_OFFSETS.length; ++i) {
            this.candidateYaws[i] = RiseRotationMath.snapYaw(moveYaw + YAW_OFFSETS[i]);
        }
        this.candidateYaws[YAW_OFFSETS.length] = directYaw;
        float best = Float.MAX_VALUE;
        float bestYaw = 0.0f;
        float bestPitch = 0.0f;
        for (int index = 0; index < this.candidateYaws.length; ++index) {
            float candidate = this.candidateYaws[index];
            boolean duplicate = false;
            for (int previous = 0; previous < index; ++previous) {
                if (Math.abs(MathHelper.func_76142_g(candidate - this.candidateYaws[previous])) < 0.1f) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate) {
                continue;
            }
            float matchedPitch = Float.NaN;
            if (this.matches(candidate, directPitch, strict)) {
                matchedPitch = directPitch;
            } else {
                for (float offset : PITCH_OFFSETS) {
                    float p = MathHelper.func_76131_a(82.0f + offset, -89.9f, 89.9f);
                    if (!this.matches(candidate, p, strict)) {
                        continue;
                    }
                    matchedPitch = p;
                    break;
                }
            }
            if (Float.isNaN(matchedPitch)) {
                continue;
            }
            float dy = Math.abs(MathHelper.func_76142_g(candidate - previousYaw));
            float dp = Math.abs(matchedPitch - previousPitch);
            float back = Math.abs(MathHelper.func_76142_g(candidate - backYaw));
            float score = dy * dy + dp * dp + back * back * 0.25f
                    + Math.abs(MathHelper.func_76142_g(candidate - RiseRotationMath.snapYaw(candidate))) * 0.001f;
            if (!(score < best)) {
                continue;
            }
            best = score;
            bestYaw = candidate;
            bestPitch = matchedPitch;
        }
        if (best < Float.MAX_VALUE) {
            this.yaw = bestYaw;
            this.pitch = bestPitch;
        } else if (this.aimPoint == null && this.face.func_96559_d() == 0) {
            this.yaw = MathHelper.func_76142_g((float) Math.toDegrees(Math.atan2(-this.face.func_82599_e(), -this.face.func_82601_c())) - 90.0f);
            this.pitch = 82.0f;
        } else {
            this.yaw = directYaw;
            this.pitch = directPitch;
        }
    }

    private MovingObjectPosition trace(float yaw, float pitch) {
        return PlayerUtils.rayTraceBlocks(RiseTellyScaffold.mc.field_71442_b.func_78757_d(), yaw, pitch);
    }

    private boolean matches(float yaw, float pitch, boolean strict) {
        MovingObjectPosition hit = this.trace(yaw, pitch);
        return hit != null && hit.field_72313_a == MovingObjectPosition.MovingObjectType.BLOCK
                && this.support.equals(hit.func_178782_a()) && (!strict || hit.field_178784_b == this.face);
    }

    private Vec3 faceCenter() {
        return new Vec3((double) this.support.func_177958_n() + 0.5 + (double) this.face.func_82601_c() * 0.5,
                (double) this.support.func_177956_o() + 0.5 + (double) this.face.func_96559_d() * 0.5,
                (double) this.support.func_177952_p() + 0.5 + (double) this.face.func_82599_e() * 0.5);
    }

    private static Vec3 facePoint(BlockPos pos, EnumFacing side, double v, double h) {
        double x;
        double y;
        double z;
        if (side.func_82601_c() != 0) {
            x = (double) pos.func_177958_n() + (side.func_82601_c() > 0 ? 1.0 : 0.0);
            y = (double) pos.func_177956_o() + v;
            z = (double) pos.func_177952_p() + h;
        } else if (side.func_82599_e() != 0) {
            x = (double) pos.func_177958_n() + h;
            y = (double) pos.func_177956_o() + v;
            z = (double) pos.func_177952_p() + (side.func_82599_e() > 0 ? 1.0 : 0.0);
        } else {
            x = (double) pos.func_177958_n() + h;
            y = (double) pos.func_177956_o() + (side.func_96559_d() > 0 ? 1.0 : 0.0);
            z = (double) pos.func_177952_p() + v;
        }
        return new Vec3(x, y, z);
    }

    private Vec3 findVisiblePoint(Vec3 eyes, BlockPos blockPos, EnumFacing side, double reachSquared) {
        for (double v : FACE_VERTICAL) {
            for (double h : FACE_HORIZONTAL) {
                Vec3 point = RiseTellyScaffold.facePoint(blockPos, side, v, h);
                if (!this.reachesFace(eyes, point, blockPos, side, reachSquared)) {
                    continue;
                }
                return point;
            }
        }
        return null;
    }

    private boolean selectVisibleFace() {
        Vec3 eyes = this.player.func_174824_e(1.0f);
        double reach = (double) RiseTellyScaffold.mc.field_71442_b.func_78757_d();
        double reachSq = reach * reach;
        if (this.block(this.support.func_177958_n(), this.support.func_177956_o(), this.support.func_177952_p()) == 1) {
            Vec3 point = this.findVisiblePoint(eyes, this.support, this.face, reachSq);
            if (point != null) {
                this.aimPoint = point;
                return true;
            }
        }
        BlockPos bestSupport = null;
        EnumFacing bestFace = null;
        Vec3 bestPoint = null;
        double bestScore = Double.MAX_VALUE;
        float refYaw = RotationManager.lastYaw;
        for (EnumFacing direction : SUPPORT_DIRECTIONS) {
            BlockPos adjacent = this.target.func_177972_a(direction);
            if (this.block(adjacent.func_177958_n(), adjacent.func_177956_o(), adjacent.func_177952_p()) != 1) {
                continue;
            }
            EnumFacing side = direction.func_176734_d();
            Vec3 point2 = this.findVisiblePoint(eyes, adjacent, side, reachSq);
            if (point2 == null) {
                continue;
            }
            float aimYaw = (float) Math.toDegrees(Math.atan2(point2.field_72449_c - eyes.field_72449_c, point2.field_72450_a - eyes.field_72450_a)) - 90.0f;
            double score = Math.abs(MathHelper.func_76142_g(aimYaw - refYaw));
            if (direction.func_96559_d() != 0) {
                score += 180.0;
            }
            if (!(score < bestScore)) {
                continue;
            }
            bestScore = score;
            bestSupport = adjacent;
            bestFace = side;
            bestPoint = point2;
        }
        if (bestSupport == null) {
            return false;
        }
        this.support = bestSupport;
        this.face = bestFace;
        this.aimPoint = bestPoint;
        return true;
    }

    private boolean reachesFace(Vec3 eyes, Vec3 point, BlockPos block, EnumFacing face, double reachSquared) {
        if (eyes.func_72436_e(point) > reachSquared) {
            return false;
        }
        Vec3 end = point.func_72441_c((double) (-face.func_82601_c()) * 0.001, (double) (-face.func_96559_d()) * 0.001,
                (double) (-face.func_82599_e()) * 0.001);
        MovingObjectPosition hit = this.world.func_147447_a(eyes, end, false, false, false);
        return hit != null && block.equals(hit.func_178782_a()) && hit.field_178784_b == face;
    }

    private boolean selectFace() {
        EnumFacing best = null;
        double score = Double.MAX_VALUE;
        for (EnumFacing side : HORIZONTAL) {
            if (this.block(this.target.func_177958_n() + side.func_82601_c(), this.target.func_177956_o(),
                    this.target.func_177952_p() + side.func_82599_e()) != 1) {
                continue;
            }
            double angle = Math.toDegrees(Math.atan2(side.func_82599_e(), side.func_82601_c())) % 360.0;
            double difference = Math.abs(MathHelper.func_76138_g(angle - (double) (RotationManager.lastYaw % 360.0f + 90.0f)));
            if (!(difference < score)) {
                continue;
            }
            best = side;
            score = difference;
        }
        if (best == null && this.block(this.target.func_177958_n(), this.target.func_177956_o() - 1, this.target.func_177952_p()) == 1) {
            best = EnumFacing.DOWN;
        }
        if (best == null && this.block(this.target.func_177958_n(), this.target.func_177956_o() + 1, this.target.func_177952_p()) == 1) {
            best = EnumFacing.UP;
        }
        if (best == null) {
            return false;
        }
        this.support = this.target.func_177972_a(best);
        this.face = best.func_176734_d();
        return true;
    }

    private int block(int x, int y, int z) {
        Block block = this.world.func_180495_p(this.scratch.func_181079_c(x, y, z)).func_177230_c();
        if (block.func_176200_f(this.world, this.scratch)) {
            return 0;
        }
        return block == Blocks.field_150486_ae || block == Blocks.field_150447_bR || block == Blocks.field_150467_bQ
                || block == Blocks.field_150462_ai || block == Blocks.field_150460_al || block == Blocks.field_150470_am
                || block == Blocks.field_150438_bZ || block == Blocks.field_150409_cd || block == Blocks.field_150367_z
                || block == Blocks.field_150323_B || block == Blocks.field_150421_aI ? 2 : 1;
    }

    static int selectBlockSlot(InventoryPlayer inventory, int visible, int retained, int previousCount) {
        ItemStack displayed = inventory.func_70301_a(visible);
        if (RiseTellyScaffold.usable(displayed) && displayed.field_77994_a > 5) {
            return visible;
        }
        ItemStack active = retained >= 0 ? inventory.func_70301_a(retained) : null;
        if (RiseTellyScaffold.usable(active) && active.field_77994_a > 5) {
            return retained;
        }
        int fallback = -1;
        int mostBlocks = 0;
        for (int slot = 0; slot < 9; ++slot) {
            if (slot == retained) {
                continue;
            }
            ItemStack stack = inventory.func_70301_a(slot);
            if (!RiseTellyScaffold.usable(stack)) {
                continue;
            }
            if (stack.field_77994_a > 5) {
                return slot;
            }
            if (stack.field_77994_a > mostBlocks) {
                fallback = slot;
                mostBlocks = stack.field_77994_a;
            }
        }
        if (RiseTellyScaffold.usable(active) && (previousCount <= 5 || fallback < 0)) {
            return retained;
        }
        if (!RiseTellyScaffold.usable(active) && RiseTellyScaffold.usable(displayed)) {
            return visible;
        }
        return fallback;
    }

    static boolean usable(ItemStack stack) {
        if (stack == null || stack.field_77994_a <= 0 || !(stack.func_77973_b() instanceof ItemBlock)) {
            return false;
        }
        Block block = ((ItemBlock) stack.func_77973_b()).func_179223_d();
        return block.func_149730_j() || block instanceof BlockGlass || block instanceof BlockStainedGlass
                || block instanceof BlockTNT || block instanceof BlockEndPortalFrame;
    }

    private boolean hasRawMovementKeys() {
        return RiseTellyScaffold.mc.field_71474_y.field_74351_w.func_151470_d()
                || RiseTellyScaffold.mc.field_71474_y.field_74368_y.func_151470_d()
                || RiseTellyScaffold.mc.field_71474_y.field_74370_x.func_151470_d()
                || RiseTellyScaffold.mc.field_71474_y.field_74366_z.func_151470_d();
    }

    private float rawForward() {
        float forward = 0.0f;
        if (RiseTellyScaffold.mc.field_71474_y.field_74351_w.func_151470_d()) {
            forward += 1.0f;
        }
        if (RiseTellyScaffold.mc.field_71474_y.field_74368_y.func_151470_d()) {
            forward -= 1.0f;
        }
        return forward;
    }

    private float rawStrafe() {
        float strafe = 0.0f;
        if (RiseTellyScaffold.mc.field_71474_y.field_74370_x.func_151470_d()) {
            strafe += 1.0f;
        }
        if (RiseTellyScaffold.mc.field_71474_y.field_74366_z.func_151470_d()) {
            strafe -= 1.0f;
        }
        return strafe;
    }

    private boolean hasMovementInput() {
        if (this.hasRawMovementKeys()) {
            return this.rawForward() != 0.0f || this.rawStrafe() != 0.0f;
        }
        return this.player.field_70701_bs != 0.0f || this.player.field_70702_br != 0.0f;
    }

    private float movementYaw() {
        float result;
        float strafe;
        float forward;
        if (this.hasRawMovementKeys()) {
            forward = this.rawForward();
            strafe = this.rawStrafe();
            result = this.player.field_70177_z;
        } else {
            forward = this.player.field_70701_bs;
            strafe = this.player.field_70702_br;
            result = RotationManager.lastYaw;
        }
        if (forward < 0.0f) {
            result += 180.0f;
        }
        float factor = forward < 0.0f ? -0.5f : (forward > 0.0f ? 0.5f : 1.0f);
        if (strafe > 0.0f) {
            result -= 90.0f * factor;
        }
        if (strafe < 0.0f) {
            result += 90.0f * factor;
        }
        return MathHelper.func_76142_g(result);
    }

    private boolean enoughMovement() {
        if (this.hasRawMovementKeys()) {
            return RiseTellyScaffold.enoughMovement(this.rawForward(), this.rawStrafe());
        }
        return RiseTellyScaffold.enoughMovement(this.player.field_70701_bs, this.player.field_70702_br);
    }

    private static boolean enoughMovement(float forward, float strafe) {
        return Math.abs(forward) >= 0.8f || Math.abs(strafe) >= 0.8f;
    }

    private static boolean axisAligned(float yaw) {
        float angle = Math.abs(MathHelper.func_76142_g(yaw) % 90.0f);
        return angle <= 10.0f || angle >= 80.0f;
    }

    /** Returns the rotation to send while the mode aims at a block, or null. */
    float[] getRotations() {
        if (!this.active || !this.hasAim || this.player != RiseTellyScaffold.mc.field_71439_g || this.world != RiseTellyScaffold.mc.field_71441_e) {
            return null;
        }
        return new float[]{this.quantized[0], this.quantized[1]};
    }

    void motion() {
        if (this.active() && this.player.field_71158_b.field_78900_b < 0.8f) {
            this.player.func_70031_b(false);
        }
    }

    void sent(Packet<?> packet) {
        if (packet instanceof C03PacketPlayer) {
            this.packetBusy = false;
        } else if (packet instanceof C02PacketUseEntity || packet instanceof C0EPacketClickWindow
                || packet instanceof C0DPacketCloseWindow
                || packet instanceof C16PacketClientStatus
                && ((C16PacketClientStatus) packet).func_149435_c() == C16PacketClientStatus.EnumState.OPEN_INVENTORY_ACHIEVEMENT) {
            this.packetBusy = true;
        }
        if (this.recoveryBlocks > 0 && packet instanceof C08PacketPlayerBlockPlacement) {
            C08PacketPlayerBlockPlacement placement = (C08PacketPlayerBlockPlacement) packet;
            if (placement.func_149568_f() != 255 && placement.func_149574_g() != null
                    && placement.func_149574_g().func_77973_b() instanceof ItemBlock) {
                --this.recoveryBlocks;
            }
        }
    }

    void setback() {
        this.pendingSetback = true;
    }

    boolean active() {
        return this.active && this.player == RiseTellyScaffold.mc.field_71439_g && this.world == RiseTellyScaffold.mc.field_71441_e;
    }

    int serverSlot(int original) {
        return this.active() && this.serverSlot >= 0 ? this.serverSlot : original;
    }

    boolean safeWalk() {
        return this.active() && this.safeWalk.isToggled();
    }

    void pause() {
        if (this.jumpInjected && this.player == RiseTellyScaffold.mc.field_71439_g && this.player != null) {
            this.player.field_71158_b.field_78901_c = false;
        }
        this.jumpInjected = false;
        this.diagonalPlacement = false;
        this.hasAim = false;
        this.active = false;
        this.serverSlot = -1;
        if (this.player == RiseTellyScaffold.mc.field_71439_g && this.world == RiseTellyScaffold.mc.field_71441_e
                && RiseTellyScaffold.mc.field_71442_b != null) {
            PlayerUtils.syncCurrentPlayItem();
        }
    }

    void render() {
        if (this.render.isToggled() && this.active()) {
            this.owner.renderRiseCount(this.totalBlocks());
        }
    }

    int totalBlocks() {
        if (!ok()) {
            return 0;
        }
        int count = 0;
        for (int slot = 0; slot < 9; ++slot) {
            ItemStack stack = RiseTellyScaffold.mc.field_71439_g.field_71071_by.func_70301_a(slot);
            if (!RiseTellyScaffold.usable(stack)) {
                continue;
            }
            count += stack.field_77994_a;
        }
        return count;
    }
}
