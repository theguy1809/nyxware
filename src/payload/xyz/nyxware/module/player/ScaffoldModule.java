package xyz.nyxware.module.player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C07PacketPlayerDigging;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.network.play.server.S27PacketExplosion;
import net.minecraft.potion.Potion;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.util.Vec3i;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.input.Mouse;

import xyz.nyxware.client.Hypixel;
import xyz.nyxware.client.Irc;
import xyz.nyxware.client.Legit;
import xyz.nyxware.client.Overlay;
import xyz.nyxware.event.MotionEvent;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.SettingsModule;
import xyz.nyxware.module.movement.LongJumpModule;
import xyz.nyxware.module.player.AutoSwapModule;
import xyz.nyxware.module.player.NoRotateModule;
import xyz.nyxware.module.player.SafeWalkModule;
import xyz.nyxware.module.player.TowerModule;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.Setting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.BlockUtils;
import xyz.nyxware.util.FakeRotation;
import xyz.nyxware.util.ItemUtils;
import xyz.nyxware.util.KeyUtils;
import xyz.nyxware.util.MathUtils;
import xyz.nyxware.util.MoveUtils;
import xyz.nyxware.util.PacketUtils;
import xyz.nyxware.util.PlayerUtils;
import xyz.nyxware.util.Render3D;
import xyz.nyxware.util.RenderUtils;
import xyz.nyxware.util.RotationManager;
import xyz.nyxware.util.RotationUtils;
import xyz.nyxware.util.SwapSlot;
import xyz.nyxware.util.Theme;
import xyz.nyxware.util.WorldUtils;

/**
 * Scaffold, ported from the newer client build.
 *
 * Two modes: Classic (the classic placement, rotation and fast scaffold logic)
 * and Rise Telly (the telly-bridge logic in RiseTellyScaffold).
 */
public class ScaffoldModule extends Module {
    private static final Minecraft mc = Minecraft.func_71410_x();

    public SliderSetting modeSetting;
    final RiseTellyScaffold riseTelly;
    private int activeMode;
    private volatile int heldBlockSlot = -1;
    private int heldBlockCount;
    private EntityPlayerSP heldSlotPlayer;
    private net.minecraft.world.World heldSlotWorld;

    public static ScaffoldModule instance;
    public static SliderSetting motion;
    public static SliderSetting rotationSetting;
    public static SliderSetting fakeRotationSetting;
    public static SliderSetting fastScaffoldSetting;
    public static SliderSetting fastScaffoldRmbSetting;
    public static SliderSetting fastScaffoldMotion;
    public static SliderSetting multiPlaceSetting;
    public static SliderSetting precisionSetting;
    public static SliderSetting sneakEvery;
    public static SliderSetting speedBoost;
    public static SliderSetting highlightTheme;
    private static ButtonSetting spoofItem;
    public static ButtonSetting autoSwap;
    public static ButtonSetting cancelKnockback;
    public static ButtonSetting highlightBlocks;
    public static ButtonSetting jumpFacingForward;
    public static ButtonSetting keepYWithSpeed;
    public static ButtonSetting legitMotion;
    public static ButtonSetting safeWalk;
    public static ButtonSetting showBlockCount;
    public static ButtonSetting silentSwing;
    public static ButtonSetting slowOnEnable;
    public static ButtonSetting slowSpeedPotion;
    public static ButtonSetting tower;
    public static ButtonSetting legit;
    private static boolean speedKeptY;
    public static Rotation rotation;
    public static FakeRotation fakeRotation;
    public static FastScaffold fastScaffold;
    private static FastScaffold lastFastScaffold;
    public static MultiPlace multiPlace;
    public static RotationUtils.Precision precision;
    public static Theme theme;
    public static boolean active;
    public static boolean disablingModule;
    private static boolean fastEnabled;
    private static boolean rightHeld;
    public static int keptY;
    private static int searchMode;
    public static int legitTicks;
    public static int delay;
    public static int enableTick;
    public static int jumpState;
    public static int startTick;
    private static int jumpTick;
    private static int airBelowTicks;
    private static int placedCount;
    public static int pausedTicks;
    private static boolean sneakQueued;
    private static boolean smoothSnap;
    private static BlockPos lastPlaced;
    private static float aimYaw;
    private static float aimPitch;
    private static float smoothLimit;
    private static float legitYaw;
    private static float restPitch;
    private static double yawOffset;
    private static long placedAt;
    public static long startedAt;
    public static float startPitch;
    private static long stoppedAt;
    private static long smoothAt;
    private static final HashMap<BlockPos, Long> placed = new HashMap<BlockPos, Long>();
    public static String countText;
    private static int originalSlot;
    private static boolean hasSwapped;
    private static float lastPlayerYaw;
    private static Float smoothYaw;
    private static EntityPlayerSP sessionPlayer;
    private static final EnumFacing[] SIDES;
    private static final BlockPos.MutableBlockPos SCRATCH;

    public ScaffoldModule(int key) {
        super("Scaffold", Category.player, key);
        instance = this;
        this.modeSetting = null;
        this.riseTelly = new RiseTellyScaffold(this);
    }

    @Override
    public void link() {
        this.bind();
        this.modeSetting = this.findSlider("Mode");
        motion = (SliderSetting) ModuleManager.setting(this, "Motion");
        rotationSetting = (SliderSetting) ModuleManager.setting(this, "Rotation");
        fakeRotationSetting = (SliderSetting) ModuleManager.setting(this, "Rotation (fake)");
        fastScaffoldSetting = (SliderSetting) ModuleManager.setting(this, "Fast scaffold");
        fastScaffoldRmbSetting = (SliderSetting) ModuleManager.setting(this, "Fast scaffold RMB");
        fastScaffoldMotion = (SliderSetting) ModuleManager.setting(this, "Fast scaffold motion");
        multiPlaceSetting = (SliderSetting) ModuleManager.setting(this, "Multi-place");
        precisionSetting = (SliderSetting) ModuleManager.setting(this, "Precision");
        sneakEvery = (SliderSetting) ModuleManager.setting(this, "Sneak every");
        speedBoost = (SliderSetting) ModuleManager.setting(this, "Speed boost");
        highlightTheme = (SliderSetting) ModuleManager.setting(this, "Highlight theme");
        autoSwap = (ButtonSetting) ModuleManager.setting(this, "Auto swap");
        cancelKnockback = (ButtonSetting) ModuleManager.setting(this, "Cancel knockback");
        highlightBlocks = (ButtonSetting) ModuleManager.setting(this, "Highlight blocks");
        jumpFacingForward = (ButtonSetting) ModuleManager.setting(this, "Jump facing forward");
        keepYWithSpeed = (ButtonSetting) ModuleManager.setting(this, "Keep Y with speed");
        legitMotion = (ButtonSetting) ModuleManager.setting(this, "Legit motion");
        safeWalk = (ButtonSetting) ModuleManager.setting(this, "SafeWalk");
        showBlockCount = (ButtonSetting) ModuleManager.setting(this, "Show block count");
        silentSwing = (ButtonSetting) ModuleManager.setting(this, "Silent swing");
        slowOnEnable = (ButtonSetting) ModuleManager.setting(this, "Slow on enable");
        slowSpeedPotion = (ButtonSetting) ModuleManager.setting(this, "Slow speed potion");
        tower = (ButtonSetting) ModuleManager.setting(this, "Tower");
        spoofItem = (ButtonSetting) ModuleManager.setting(this, "Spoof item");
        legit = (ButtonSetting) ModuleManager.setting(this, "Legit");
        this.riseTelly.link();
        this.guiUpdate();
    }

    private void bind() {
        // mode is bound in guiUpdate through the setting lookup below
    }

    @Override
    public boolean isScaffolding() {
        return this.mode() == 1 ? this.riseTelly.active() : active;
    }

    @Override
    public FakeRotation fakeRotation() {
        return fakeRotation;
    }

    @Override
    public long fakeRotationStart() {
        return startedAt;
    }

    @Override
    public float fakeRotationStartPitch() {
        return startPitch;
    }

    private SliderSetting findSlider(String name) {
        for (Setting setting : this.getSettings()) {
            if (setting instanceof SliderSetting && name.equals(setting.getName())) {
                return (SliderSetting) setting;
            }
        }
        return null;
    }

    private int mode() {
        SliderSetting setting = this.modeSetting;
        if (setting == null) {
            setting = this.findSlider("Mode");
        }
        if (setting == null) {
            return 0;
        }
        int value = (int) setting.getInput();
        return value <= 0 ? 0 : 1;
    }

    @SubscribeEvent
    public void onMouse(MouseEvent e) {
        if (!(e.buttonstate && e.button >= 0 && this.isEnabled()
                && (active || (this.mode() == 1 && this.riseTelly.active()))
                && ScaffoldModule.mc.field_71462_r == null)) {
            return;
        }
        int keyCode = e.button - 100;
        if (keyCode == ScaffoldModule.mc.field_71474_y.field_74312_F.func_151463_i()
                || keyCode == ScaffoldModule.mc.field_71474_y.field_74313_G.func_151463_i()) {
            e.setCanceled(true);
        }
    }

    @Override
    public void onEnable() {
        ScaffoldModule.clearState();
        this.activeMode = this.mode();
        this.syncHeldBlock();
        if (this.activeMode == 1) {
            this.riseTelly.enable();
            return;
        }
        this.enableClassic();
    }

    private boolean nullCheck() {
        return ScaffoldModule.mc.field_71439_g != null && ScaffoldModule.mc.field_71441_e != null;
    }

    private void enableClassic() {
        if (!this.nullCheck()) {
            return;
        }
        sessionPlayer = ScaffoldModule.mc.field_71439_g;
        this.guiUpdate();
        placed.clear();
        lastPlayerYaw = ScaffoldModule.mc.field_71439_g.field_70177_z;
        if (autoSwap.isToggled()) {
            AutoSwapModule.remember(SwapSlot.Scaffold);
        }
        restPitch = ScaffoldModule.randomFloat(84.5f, 87.5f);
        yawOffset = RotationUtils.randomOffset();
        if (!ScaffoldModule.mc.field_71439_g.field_70122_E) {
            delay = 3;
        } else if (PlayerUtils.potionLevel(Potion.field_76430_j) <= 3 && PlayerUtils.nearEdge(0.2) && ScaffoldModule.countBlocks() > 0) {
            jumpState = 2;
            jumpTick = ScaffoldModule.mc.field_71439_g.field_70173_aa;
            delay = 4;
        }
    }

    @Override
    public void onDisable() {
        this.releaseHeldBlock(true);
        if (this.activeMode == 1) {
            this.riseTelly.disable();
            ScaffoldModule.clearState();
            return;
        }
        this.disableClassic();
    }

    private void disableClassic() {
        if (!this.nullCheck()) {
            ScaffoldModule.clearState();
            return;
        }
        disablingModule = true;
        ScaffoldModule.stop();
        legitTicks = 0;
        delay = 0;
        airBelowTicks = 0;
        pausedTicks = 0;
        placedCount = 0;
        placedAt = 0L;
        double d = MoveUtils.speed();
        if (d > 0.34) {
            ScaffoldModule.multiplyMotion((0.29 + 0.02 * Math.random()) / d, false);
        }
        disablingModule = false;
        ScaffoldModule.restoreSlot();
    }

    @Override
    public void guiUpdate() {
        boolean rise = this.mode() == 1;
        boolean classic = !rise;
        if (!classic) {
            this.riseTelly.visible(true);
            return;
        }
        // Rise Telly settings are hidden in Classic mode.
        this.riseTelly.visible(false);
        rotation = Rotation.values()[(int) rotationSetting.getInput()];
        fakeRotation = FakeRotation.values()[(int) fakeRotationSetting.getInput()];
        fastScaffold = FastScaffold.values()[(int) (rightHeld ? fastScaffoldRmbSetting.getInput() : fastScaffoldSetting.getInput())];
        multiPlace = MultiPlace.values()[(int) multiPlaceSetting.getInput()];
        precision = RotationUtils.Precision.values()[(int) precisionSetting.getInput()];
        if (highlightTheme != null) {
            theme = Theme.values()[(int) highlightTheme.getInput()];
        }
        TowerModule.setFromScaffold(tower);
    }

    @Override
    public String getInfo() {
        if (this.mode() == 1) {
            return "Rise Telly";
        }
        if (fastScaffold == FastScaffold.Disabled) {
            return rotationSetting.getDisplay(false);
        }
        if (ScaffoldModule.fastScaffold.jump) {
            return "Jump";
        }
        if (ScaffoldModule.fastScaffold.keepY) {
            return "Keep-Y";
        }
        if (fastScaffold == FastScaffold.Constant_A || fastScaffold == FastScaffold.Constant_B) {
            return "Constant";
        }
        if (fastScaffold == FastScaffold.Float_A || fastScaffold == FastScaffold.Float_B) {
            return "Float";
        }
        return fastScaffold.name().replace("_", " ");
    }

    private static void updateCount() {
        int n = ScaffoldModule.countBlocks();
        String color = null;
        if (n <= 5) {
            color = "\u00a7c";
        } else if (n <= 15) {
            color = "\u00a76";
        } else if (n <= 25) {
            color = "\u00a7e";
        }
        countText = color == null ? n + " blocks" : color + n + "\u00a7f blocks";
    }

    public static void renderPlaced() {
        if (placed.isEmpty()) {
            return;
        }
        long l = System.currentTimeMillis();
        Iterator<Map.Entry<BlockPos, Long>> iterator = placed.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BlockPos, Long> entry = iterator.next();
            long l2 = l - Math.abs(entry.getValue());
            float f = (float) l2 / 500.0f;
            if (f >= 1.0f) {
                iterator.remove();
                continue;
            }
            if (!highlightBlocks.isToggled()) {
                continue;
            }
            float f2 = 255.0f - Math.min(f * 255.0f, 255.0f);
            Render3D.block(entry.getKey(), RenderUtils.withAlpha(theme == null ? Theme.DEFAULT.getRGB(0.0) : theme.getRGB(0.0), (int) f2), true, false);
        }
    }

    private static BlockPos place(BlockPos last, ItemStack itemStack) {
        itemStack = ScaffoldModule.mc.field_71439_g.field_71071_by.func_70301_a(ScaffoldModule.serverSlot(ScaffoldModule.mc.field_71439_g.field_71071_by.field_70461_c));
        if (!ItemUtils.isScaffoldBlock(itemStack)) {
            return null;
        }
        BlockPos target = ScaffoldModule.search(last);
        if (target == null) {
            return null;
        }
        EnumFacing facing = ScaffoldModule.faceFor(target, null);
        if (facing == null) {
            return null;
        }
        BlockPos against = target.func_177972_a(facing.func_176734_d());
        if (airBelowTicks > 0) {
            float yaw = aimYaw;
            float pitch = aimPitch;
            MovingObjectPosition hit = ScaffoldModule.aim(against, facing, -170.0f, RotationManager.lastYaw);
            if (hit == null) {
                return last == null ? null : ScaffoldModule.place(null, itemStack);
            }
            switch (rotation.ordinal()) {
                case 3: {
                    float f3 = PlayerUtils.movementAngle();
                    if (!(Math.abs(f3 - aimYaw) < 100.0f)) {
                        break;
                    }
                    float f4 = aimYaw - f3;
                    f4 = (f4 + 540.0f) % 360.0f - 180.0f;
                    float f6 = 0.0f;
                    if (Math.abs(f4) >= 10.0f) {
                        f6 = Math.max(-10.0f, Math.min(f4, 10.0f));
                    }
                    aimYaw = f3 + f6;
                    if (!ScaffoldModule.mc.field_71439_g.field_70122_E) {
                        break;
                    }
                    aimPitch = 82.5f;
                    break;
                }
                case 4: {
                    if (pitch == 100.0f || PlayerUtils.rayTraceBlock(against, null, ScaffoldModule.mc.field_71442_b.func_78757_d(), yaw, pitch) == null) {
                        break;
                    }
                    aimYaw = yaw;
                    aimPitch = pitch;
                    break;
                }
            }
            Vec3 vec3 = hit.field_72307_f;
            if (ScaffoldModule.mc.field_71442_b.func_178890_a(ScaffoldModule.mc.field_71439_g, ScaffoldModule.mc.field_71441_e, itemStack, against, facing, vec3)) {
                PlayerUtils.swing(silentSwing.isToggled(), true);
                if (searchMode == 1 || searchMode == 2 && ScaffoldModule.fastScaffold.keepY) {
                    ScaffoldModule.fastScaffold.ticks = ScaffoldModule.mc.field_71439_g.field_70173_aa;
                }
                lastPlaced = target;
                placedAt = System.currentTimeMillis();
                placed.put(target, placedAt);
                airBelowTicks = 0;
                return target;
            }
        } else if (PlayerUtils.isMoving() && Math.random() > 0.8) {
            PlayerUtils.syncCurrentPlayItem();
            PacketUtils.send(new C08PacketPlayerBlockPlacement(itemStack));
        }
        return null;
    }

    private static BlockPos search(BlockPos last) {
        ArrayList<Vec3> list = new ArrayList<Vec3>();
        searchMode = 0;
        if (keepYWithSpeed.isToggled() && ScaffoldModule.speedActive()) {
            if (ScaffoldModule.mc.field_71439_g.field_70122_E) {
                keptY = MathHelper.func_76128_c(ScaffoldModule.mc.field_71439_g.field_70163_u) - 1;
                speedKeptY = true;
            }
            if (speedKeptY) {
                searchMode = 2;
                return ScaffoldModule.candidates(list, searchMode, keptY) ? ScaffoldModule.firstPlaceable(list, last) : null;
            }
        } else if (speedKeptY) {
            speedKeptY = false;
            keptY = -1;
        }
        if (keptY != -1 && fastScaffold.canFastScaffold()) {
            int decimals = PlayerUtils.posYDecimals();
            if (fastScaffold == FastScaffold.Jump_A) {
                searchMode = decimals == 1661 || decimals == 2492 && ScaffoldModule.mc.field_71439_g.field_70181_x > 0.0 ? 1 : 2;
            } else if (fastScaffold == FastScaffold.Jump_B || fastScaffold == FastScaffold.Jump_C || fastScaffold == FastScaffold.Jump_D) {
                if (ScaffoldModule.mc.field_71439_g.field_70173_aa - ScaffoldModule.fastScaffold.ticks > 4
                        && ScaffoldModule.mc.field_71439_g.field_70163_u - (double) keptY < ScaffoldModule.fastScaffold.height
                        && ScaffoldModule.mc.field_71439_g.field_70181_x < -0.1) {
                    searchMode = 1;
                    if (ScaffoldModule.fastScaffold.ticks == 0) {
                        ScaffoldModule.multiplyMotion(0.4, false);
                    }
                } else {
                    searchMode = 2;
                }
            } else if (ScaffoldModule.fastScaffold.keepY) {
                searchMode = 2;
            } else if (fastScaffold == FastScaffold.Float_A) {
                if (ScaffoldModule.mc.field_71439_g.field_70122_E && ScaffoldModule.mc.field_71439_g.field_70173_aa - enableTick > 0) {
                    keptY = -1;
                } else {
                    searchMode = 2;
                }
            }
        }
        return ScaffoldModule.candidates(list, searchMode, keptY) ? ScaffoldModule.firstPlaceable(list, last) : null;
    }

    private static boolean candidates(List<Vec3> list, int mode, int y) {
        for (int i = -5; i <= 5; ++i) {
            for (int j = -5; j <= 5; ++j) {
                for (int k = -3; k <= -1; ++k) {
                    int n4 = MathHelper.func_76128_c(ScaffoldModule.mc.field_71439_g.field_70163_u) + k;
                    if (mode > 0 && n4 != y) {
                        continue;
                    }
                    double d2 = ScaffoldModule.mc.field_71439_g.field_70165_t + (double) i;
                    double d = ScaffoldModule.mc.field_71439_g.field_70161_v + (double) j;
                    SCRATCH.func_181079_c(MathHelper.func_76128_c(d2), n4, MathHelper.func_76128_c(d));
                    if (BlockUtils.isReplaceable(SCRATCH)) {
                        continue;
                    }
                    block8:
                    for (int n3 = -1; n3 <= 1; n3 += 2) {
                        switch (mode) {
                            case 0: {
                                list.add(new Vec3(d2 + (double) n3, (double) n4, d));
                                list.add(new Vec3(d2, (double) n4, d + (double) n3));
                            }
                            case 1: {
                                list.add(new Vec3(d2, (double) (n4 + n3), d));
                                continue block8;
                            }
                            case 2: {
                                list.add(new Vec3(d2 + (double) n3, (double) n4, d));
                                list.add(new Vec3(d2, (double) n4, d + (double) n3));
                            }
                        }
                    }
                }
            }
        }
        if (list.isEmpty()) {
            return false;
        }
        HashSet<Long> seen = new HashSet<Long>(list.size() * 2);
        ArrayList<Vec3> unique = new ArrayList<Vec3>(list.size());
        for (Vec3 vec3 : list) {
            long l = Double.doubleToLongBits(vec3.field_72450_a) ^ Double.doubleToLongBits(vec3.field_72448_b) * 31L ^ Double.doubleToLongBits(vec3.field_72449_c) * 31L * 31L;
            if (!seen.add(l)) {
                continue;
            }
            unique.add(vec3);
        }
        list.clear();
        list.addAll(unique);
        double x = ScaffoldModule.mc.field_71439_g.field_70165_t;
        double y2 = ScaffoldModule.mc.field_71439_g.field_70163_u - 1.0;
        double z = ScaffoldModule.mc.field_71439_g.field_70161_v;
        if (!(ScaffoldModule.mc.field_71439_g.field_70122_E || PlayerUtils.jumpKeyDown() || fastScaffold.canFastScaffold())) {
            y2 -= 1.0;
        }
        final double fy = y2;
        Comparator<Vec3> comparator = Comparator.comparingDouble(p -> WorldUtils.distanceSq(x, fy, z, p));
        if (ScaffoldModule.mc.field_71439_g.field_70173_aa - startTick <= 3) {
            double yaw = ScaffoldModule.mc.field_71439_g.field_70177_z * ((float) Math.PI / 180);
            final double dirX = -Math.sin(yaw);
            final double dirZ = Math.cos(yaw);
            comparator = comparator.thenComparingDouble(p -> WorldUtils.behind(x, z, dirX, dirZ, p));
        }
        list.sort(comparator);
        return true;
    }

    private static BlockPos firstPlaceable(List<Vec3> list, BlockPos last) {
        for (Vec3 vec3 : list) {
            SCRATCH.func_181079_c(MathHelper.func_76128_c(vec3.field_72450_a), MathHelper.func_76128_c(vec3.field_72448_b), MathHelper.func_76128_c(vec3.field_72449_c));
            if (!BlockUtils.isReplaceable(SCRATCH) || ScaffoldModule.faceFor(SCRATCH, last) == null) {
                continue;
            }
            return new BlockPos(SCRATCH);
        }
        return null;
    }

    private static float[] rotations(float f, float f2) {
        float pitch;
        float yaw;
        float f10;
        float f9;
        float f8;
        float f7;
        if (!active || rotation == Rotation.None) {
            return null;
        }
        long l = ScaffoldModule.sincePlace();
        if (rotation == Rotation.Offset) {
            float f6 = (float) RotationUtils.inputAngleSigned();
            f7 = ScaffoldModule.mc.field_71439_g.field_70177_z + f6;
            f8 = (f7 % 360.0f + 360.0f) % 360.0f;
            f9 = f8 % 90.0f;
            f10 = !(f9 >= 80.0f) && !(f9 < 10.0f) ? (f9 >= 10.0f && f9 < 45.0f ? 45.0f : -45.0f) : -45.0f;
            if (!ScaffoldModule.mc.field_71439_g.field_70122_E && ScaffoldModule.rotation.groundSide != 0.0f) {
                f10 = ScaffoldModule.rotation.groundSide;
            } else {
                ScaffoldModule.rotation.groundSide = f10;
            }
            if (f10 != ScaffoldModule.rotation.side) {
                ScaffoldModule.rotation.side = f10;
                ScaffoldModule.rotation.sideJitter = (float) ((double) Math.signum(f10) * MathUtils.randomBetween(0.02, 0.08));
            }
            aimYaw = PlayerUtils.movementAngle() + (f10 + ScaffoldModule.rotation.sideJitter);
        }
        boolean jumpRotation = false;
        if (legitTicks <= 0) {
            if (fastScaffold == FastScaffold.Float_A && ScaffoldModule.fastScaffold.ticks == 1 && ScaffoldModule.mc.field_71439_g.field_70173_aa == enableTick) {
                jumpRotation = true;
            }
        } else {
            --legitTicks;
            jumpRotation = true;
        }
        if (jumpRotation) {
            f7 = -180.0f;
            f8 = aimPitch == 100.0f ? ScaffoldModule.mc.field_71439_g.field_70125_A : aimPitch;
            if (legitMotion.isToggled()) {
                if (legitTicks == 4) {
                    if ((double) (ScaffoldModule.mc.field_71439_g.field_70177_z - lastPlayerYaw) < -0.7) {
                        f7 = -f7;
                    }
                    legitYaw = f7;
                    --delay;
                    jumpRotation = false;
                } else if (legitTicks == 3) {
                    if (legitYaw > 0.0f) {
                        f7 = -f7;
                    }
                    if (rotation == Rotation.Smooth) {
                        if (delay > (legitTicks = Math.min(legitTicks, 1))) {
                            delay = legitTicks;
                        }
                        smoothSnap = true;
                    }
                    f8 = ScaffoldModule.randomFloat(20.0f, 25.0f);
                } else if (legitTicks == 2) {
                    legitYaw += ScaffoldModule.randomFloat(105.0f, 120.0f) * -Math.signum(legitYaw);
                    f7 = legitYaw;
                    f8 = ScaffoldModule.randomFloat(40.0f, 45.0f);
                } else if (legitTicks == 1) {
                    legitYaw += ScaffoldModule.randomFloat(33.0f, 35.0f) * -Math.signum(legitYaw);
                    f7 = legitYaw;
                    if (aimPitch == 100.0f || rotation == Rotation.Simple) {
                        f8 = ScaffoldModule.randomFloat(50.0f, 55.0f);
                    }
                } else if (legitTicks == 0) {
                    legitYaw += ScaffoldModule.randomFloat(29.0f, 33.0f) * -Math.signum(legitYaw);
                    f7 = legitYaw;
                    if (aimPitch == 100.0f || rotation == Rotation.Simple) {
                        f8 = ScaffoldModule.randomFloat(65.0f, 70.0f);
                    }
                }
            }
            if (rotation == Rotation.Offset && ScaffoldModule.rotation.side > 0.0f) {
                f7 = -f7;
            }
            if (jumpRotation) {
                return RotationUtils.fixSensitivity(PlayerUtils.movementAngle() + f7 + RotationUtils.randomOffset(), f8, f, f2, SafeWalkModule.scaffoldActive);
            }
        }
        if (rotation == Rotation.Smooth && lastPlaced != null && PlayerUtils.groundTicks <= 3L) {
            float yaw2 = aimYaw;
            float pitch2 = aimPitch;
            f7 = smoothLimit;
            if (smoothSnap) {
                smoothSnap = false;
                f7 = 81.0f;
                f7 += ScaffoldModule.randomFloat(-2.0f, 2.0f);
            }
            if (Math.abs(f8 = MathHelper.func_76142_g(yaw2 - f)) > f7) {
                yaw2 = f + (!(f8 > 0.0f) ? -f7 : f7);
            }
            return RotationUtils.fixSensitivity(yaw2, pitch2, f, f2, SafeWalkModule.scaffoldActive);
        }
        if (aimPitch != 100.0f && l < ScaffoldModule.holdTime()) {
            yaw = aimYaw;
            pitch = aimPitch;
            if (l > 5L && PlayerUtils.isMoving() && Math.random() > 0.3) {
                yaw = (float) ((double) yaw + MathUtils.randomBetween(0.05, 0.5) * (double) (!(Math.random() < 0.5) ? 1 : -1));
                pitch += RotationUtils.randomOffset();
            }
            float[] r = RotationUtils.fixSensitivity(yaw, pitch, f, f2, SafeWalkModule.scaffoldActive);
            yaw = r[0];
            pitch = r[1];
        } else {
            if (aimPitch != 100.0f) {
                aimPitch = 100.0f;
            }
            int n = ScaffoldModule.mc.field_71439_g.field_70173_aa - startTick;
            f8 = PlayerUtils.movementAngle();
            f9 = rotation != Rotation.Simple ? restPitch : 82.5f;
            f8 += (float) yawOffset;
            f9 += RotationUtils.randomOffset();
            if (n <= 2 && !ScaffoldModule.mc.field_71439_g.field_70122_E && ScaffoldModule.mc.field_71439_g.field_70173_aa - jumpTick > 3) {
                BlockPos target = ScaffoldModule.search(null);
                EnumFacing facing;
                if (target != null && (facing = ScaffoldModule.faceFor(target, null)) != null && facing != EnumFacing.UP) {
                    BlockPos against = target.func_177972_a(facing.func_176734_d());
                    float[] r2 = RotationUtils.searchBlockRotation(against, facing, -170.0f, precision, f, SafeWalkModule.scaffoldActive);
                    if (r2 != null) {
                        f8 = r2[0];
                        f9 = r2[1];
                    }
                }
            } else if (rotation == Rotation.Offset) {
                f8 = aimYaw;
            }
            yaw = f8;
            pitch = f9;
            if (n <= 2) {
                f10 = n != 0 ? (n != 2 ? 0.8f : 0.55f) : 0.3f;
                f10 = (float) ((double) f10 + MathUtils.randomBetween(-0.02, 0.02));
                yaw = f + f10 * (f8 - f);
                pitch = f2 + f10 * (f9 - f2);
                if (Math.abs(yaw - f8) < 5.0f) {
                    delay = 0;
                }
            }
            float[] r = RotationUtils.fixSensitivity(yaw, pitch, f, f2, SafeWalkModule.scaffoldActive);
            if ((yaw = r[0]) != f) {
                pitch = r[1];
                yawOffset = RotationUtils.randomOffset();
            } else {
                pitch = f2;
            }
        }
        return new float[]{yaw, pitch};
    }

    private static void jumpWith(double d) {
        if (legitMotion.isToggled()) {
            return;
        }
        PlayerUtils.jump(ScaffoldModule.boosted(d));
    }

    private static boolean placeExtra(ItemStack itemStack) {
        itemStack = ScaffoldModule.mc.field_71439_g.field_71071_by.func_70301_a(ScaffoldModule.serverSlot(ScaffoldModule.mc.field_71439_g.field_71071_by.field_70461_c));
        if (!ItemUtils.isScaffoldBlock(itemStack)) {
            return false;
        }
        BlockPos target = ScaffoldModule.search(lastPlaced);
        if (target == null) {
            return false;
        }
        EnumFacing facing = ScaffoldModule.faceFor(target, lastPlaced);
        if (facing == null) {
            return false;
        }
        BlockPos against = target.func_177972_a(facing.func_176734_d());
        float[] r = RotationUtils.searchBlockRotation(against, facing, -170.0f, precision, RotationManager.lastYaw, SafeWalkModule.scaffoldActive);
        if (r == null) {
            return false;
        }
        MovingObjectPosition hit = PlayerUtils.rayTraceBlock(against, null, ScaffoldModule.mc.field_71442_b.func_78757_d(), r[0], r[1]);
        if (hit == null) {
            return false;
        }
        PlayerUtils.place(hit, itemStack);
        PlayerUtils.swing(silentSwing.isToggled(), true);
        lastPlaced = target;
        placedAt = System.currentTimeMillis();
        placed.put(target, placedAt);
        return true;
    }

    private static void fastScaffoldTick() {
        rightHeld = Mouse.isButtonDown(1) && ScaffoldModule.mc.field_71462_r == null;
        fastScaffold = FastScaffold.values()[(int) (!rightHeld ? fastScaffoldSetting.getInput() : fastScaffoldRmbSetting.getInput())];
        boolean moving = PlayerUtils.isMoving();
        boolean groundMoving = ScaffoldModule.mc.field_71439_g.field_70122_E && moving;
        boolean can = fastScaffold.canFastScaffold();
        boolean sprintForward = ScaffoldModule.fastScaffold.sprint && PlayerUtils.direction().forward;
        boolean applied = false;
        if (fastScaffold == lastFastScaffold) {
            if (!can) {
                if (fastEnabled) {
                    fastEnabled = false;
                    fastScaffold.onDisable(false);
                }
            } else if (!fastEnabled) {
                fastEnabled = true;
                fastScaffold.onEnable();
            }
        } else {
            if (fastEnabled && lastFastScaffold != null) {
                lastFastScaffold.onDisable(false);
            }
            if (can) {
                fastScaffold.onEnable();
            }
            fastEnabled = can;
            lastFastScaffold = fastScaffold;
        }
        if (!can) {
            if (!TowerModule.towering && legitTicks > 0 && ScaffoldModule.mc.field_71439_g.field_70122_E) {
                delay = 0;
                legitTicks = 0;
            }
        } else {
            switch (fastScaffold.ordinal()) {
                case 2: {
                    if (!groundMoving) {
                        break;
                    }
                    double d2 = 0.153 + PlayerUtils.perSpeedLevel(0.034);
                    if (PlayerUtils.speedLevel() == 0 && PlayerUtils.isDiagonal()) {
                        d2 *= 0.87;
                    }
                    MoveUtils.strafe(d2);
                    break;
                }
                case 3: {
                    if (!groundMoving) {
                        break;
                    }
                    MoveUtils.strafe(0.181);
                    break;
                }
                case 6:
                case 7:
                case 8:
                case 9: {
                    if (!groundMoving) {
                        double d;
                        if (!moving || !jumpFacingForward.isToggled() || !(ScaffoldModule.mc.field_71439_g.field_70181_x < 0.0)
                                || (d = Math.floor(ScaffoldModule.mc.field_71439_g.field_70163_u)) - 2.0 != (double) keptY
                                || !(ScaffoldModule.mc.field_71439_g.field_70163_u + ScaffoldModule.mc.field_71439_g.field_70181_x < d)) {
                            break;
                        }
                        legitTicks = !legitMotion.isToggled() ? 1 : 5;
                        break;
                    }
                    if (ScaffoldModule.fastScaffold.state != 2) {
                        boolean newY = false;
                        if (ScaffoldModule.mc.field_71439_g.field_70173_aa - ScaffoldModule.fastScaffold.ticks > 10) {
                            keptY = (int) Math.floor(ScaffoldModule.mc.field_71439_g.field_70163_u) - 1;
                            newY = true;
                        }
                        if ((jumpFacingForward.isToggled() || FastScaffold.Float_A.state == 1 || FastScaffold.Float_B.state == 1) && newY) {
                            if (jumpFacingForward.isToggled()) {
                                legitTicks = !legitMotion.isToggled() ? 1 : 5;
                            }
                            ScaffoldModule.fastScaffold.state = 1;
                        }
                        if (ScaffoldModule.fastScaffold.state == 0) {
                            double speed = fastScaffold != FastScaffold.Jump_A ? (!sprintForward ? (!newY ? 0.545 : 0.4) : (!newY ? 0.3 : 0.25)) : (!PlayerUtils.isDiagonal() ? 0.53 : 0.37);
                            ScaffoldModule.jumpWith(speed);
                        }
                    } else {
                        ScaffoldModule.fastScaffold.state = 0;
                    }
                    ScaffoldModule.multiplyMotion(0.95, false);
                    break;
                }
                case 10:
                case 11: {
                    if (!groundMoving) {
                        double d;
                        if (!moving || !jumpFacingForward.isToggled() || !(ScaffoldModule.mc.field_71439_g.field_70181_x < 0.0)
                                || (d = Math.floor(ScaffoldModule.mc.field_71439_g.field_70163_u)) - 1.0 != (double) keptY
                                || !(ScaffoldModule.mc.field_71439_g.field_70163_u + ScaffoldModule.mc.field_71439_g.field_70181_x < d)) {
                            break;
                        }
                        legitTicks = !legitMotion.isToggled() ? 1 : 5;
                        break;
                    }
                    if (ScaffoldModule.fastScaffold.state != 2) {
                        boolean newY = false;
                        if (ScaffoldModule.mc.field_71439_g.field_70173_aa - ScaffoldModule.fastScaffold.ticks > 10) {
                            keptY = (int) Math.floor(ScaffoldModule.mc.field_71439_g.field_70163_u) - 1;
                            newY = true;
                        }
                        if ((jumpFacingForward.isToggled() || FastScaffold.Float_A.state == 1 || FastScaffold.Float_B.state == 1) && newY) {
                            if (jumpFacingForward.isToggled() && legitTicks == 0) {
                                legitTicks = !legitMotion.isToggled() ? 1 : 5;
                            }
                            ScaffoldModule.fastScaffold.state = 1;
                            ScaffoldModule.multiplyMotion(PlayerUtils.speedLevel() <= 0 ? 0.8 : 0.4, false);
                        }
                        if (ScaffoldModule.fastScaffold.state == 0) {
                            double speed = !sprintForward ? (!newY ? 0.545 : 0.54) : (!newY ? 0.3 : 0.25);
                            ScaffoldModule.jumpWith(speed);
                        }
                    } else {
                        ScaffoldModule.fastScaffold.state = 0;
                    }
                    ScaffoldModule.multiplyMotion(0.95, false);
                    break;
                }
            }
            if (!(ScaffoldModule.mc.field_71439_g.field_70122_E || fastScaffold != FastScaffold.Jump_D && fastScaffold != FastScaffold.Keep_Y_B || PlayerUtils.motionYDecimals() != 30)) {
                ScaffoldModule.mc.field_71439_g.field_70181_x -= 0.14;
            }
            if (groundMoving) {
                double d = fastScaffoldMotion.getInput();
                if (!legitMotion.isToggled() && PlayerUtils.direction().diagonal) {
                    d -= 0.02;
                }
                ScaffoldModule.multiplyMotion(d, true);
                applied = true;
            }
        }
        if (!applied && groundMoving) {
            double d = motion.getInput();
            if (!legitMotion.isToggled()) {
                if (slowSpeedPotion.isToggled()) {
                    d -= PlayerUtils.perSpeedLevel(0.17);
                }
                if (PlayerUtils.direction().diagonal) {
                    d -= 0.02;
                }
                if (ScaffoldModule.mc.field_71439_g.field_70173_aa - startTick <= 2) {
                    d -= 0.05;
                }
            }
            ScaffoldModule.multiplyMotion(d, true);
        }
    }

    private static long holdTime() {
        if (ScaffoldModule.mc.field_71439_g.func_70051_ag()) {
            return 710L;
        }
        if (!PlayerUtils.isMoving()) {
            return 460L;
        }
        return 110L;
    }

    private static void stop() {
        if (ScaffoldModule.mc.field_71439_g == null) {
            ScaffoldModule.clearState();
            return;
        }
        if (active) {
            stoppedAt = System.currentTimeMillis();
            rotation.onDisable();
            if (ScaffoldModule.mc.field_71462_r == null) {
                ScaffoldModule.restoreSlot();
            }
            if (fastEnabled) {
                fastScaffold.onDisable(true);
                fastEnabled = false;
            }
            TowerModule.stop();
            sneakQueued = false;
            smoothSnap = false;
            rightHeld = false;
            active = false;
            smoothYaw = null;
            jumpState = 1;
            if (ScaffoldModule.mc.field_71439_g.field_70122_E && rotation != Rotation.Offset) {
                ScaffoldModule.multiplyMotion(0.75, false);
            }
        }
        keptY = -1;
        lastPlaced = null;
        aimPitch = 100.0f;
    }

    public static boolean pauseForKillAura() {
        if (instance != null && instance.isEnabled() && AutoSwapModule.countBlocks() > 0) {
            if (xyz.nyxware.module.combat.KillAuraModule.stopBlocking(false)) {
                pausedTicks = 2;
            }
            return false;
        }
        return true;
    }

    public static void resetKeepY() {
        keptY = -1;
    }

    public static boolean speedActive() {
        Module speed = ModuleManager.get("Speed");
        Module bhop = ModuleManager.get("Bhop");
        return (speed != null && speed.isEnabled() || bhop != null && bhop.isEnabled())
                && !TowerModule.towering && !PlayerUtils.jumpKeyDown() && PlayerUtils.isMoving();
    }

    @Override
    public boolean stopsOnEdge() {
        return ScaffoldModule.stopOnEdge();
    }

    private static boolean stopOnEdge() {
        if (active) {
            if (safeWalk.isToggled()) {
                if (ScaffoldModule.fastScaffold.jump || ScaffoldModule.fastScaffold.keepY) {
                    return !fastScaffold.canFastScaffold();
                }
                return true;
            }
            if ((fastScaffold == FastScaffold.Float_A || fastScaffold == FastScaffold.Float_B) && fastScaffold.canFastScaffold()) {
                return true;
            }
        }
        return false;
    }

    public static EnumFacing faceFor(BlockPos pos, BlockPos only) {
        BlockPos down = pos.func_177977_b();
        if (ScaffoldModule.canPlaceAgainst(down) && (only == null || down.equals(only))) {
            return EnumFacing.UP;
        }
        double d = ScaffoldModule.mc.field_71439_g.field_70165_t - ((double) pos.func_177958_n() + 0.5);
        double d2 = ScaffoldModule.mc.field_71439_g.field_70161_v - ((double) pos.func_177952_p() + 0.5);
        EnumFacing facing = Math.abs(d) > Math.abs(d2) ? (d > 0.0 ? EnumFacing.EAST : EnumFacing.WEST) : (d2 > 0.0 ? EnumFacing.SOUTH : EnumFacing.NORTH);
        BlockPos toward = pos.func_177972_a(facing);
        if (ScaffoldModule.canPlaceAgainst(toward) && (only == null || toward.equals(only))) {
            return facing.func_176734_d();
        }
        for (EnumFacing side : SIDES) {
            BlockPos other = pos.func_177972_a(side);
            if (side == facing || !ScaffoldModule.canPlaceAgainst(other) || only != null && !other.equals(only)) {
                continue;
            }
            return side.func_176734_d();
        }
        return null;
    }

    public static void multiplyMotion(double d, boolean always) {
        if (!always && legitMotion.isToggled()) {
            return;
        }
        PlayerUtils.multiplyMotion(d);
    }

    private static double speedBonus() {
        int n = PlayerUtils.speedLevel();
        switch (n) {
            case 0: {
                return 0.0;
            }
            case 1: {
                return 0.05;
            }
            case 2: {
                return speedBoost.getInput() / 10.0;
            }
        }
        return 0.06 * (double) n;
    }

    private static void afterPlace(BlockPos pos, ItemStack itemStack) {
        if (fastScaffold == FastScaffold.Side && fastScaffold.canFastScaffold()
                && (ScaffoldModule.fastScaffold.ticks == -1 || ++ScaffoldModule.fastScaffold.ticks == 2 || ScaffoldModule.fastScaffold.ticks >= 5)) {
            if (ScaffoldModule.fastScaffold.ticks >= 5) {
                ScaffoldModule.fastScaffold.ticks = 0;
            }
            double cx = (double) pos.func_177958_n() + 0.5;
            double cz = (double) pos.func_177952_p() + 0.5;
            EnumFacing facing = null;
            switch (PlayerUtils.facing()) {
                case NORTH:
                case SOUTH: {
                    facing = ScaffoldModule.mc.field_71439_g.field_70165_t > cx ? EnumFacing.EAST : EnumFacing.WEST;
                    break;
                }
                case WEST:
                case EAST: {
                    facing = ScaffoldModule.mc.field_71439_g.field_70161_v > cz ? EnumFacing.SOUTH : EnumFacing.NORTH;
                    break;
                }
            }
            if (facing != null) {
                Vec3 vec3 = BlockUtils.hitVec(pos, facing);
                MovingObjectPosition hit = new MovingObjectPosition(MovingObjectPosition.MovingObjectType.BLOCK, vec3, facing, pos);
                if (BlockUtils.isReplaceable(BlockUtils.placedPos(hit))) {
                    PlayerUtils.place(hit, itemStack);
                    PlayerUtils.swing(silentSwing.isToggled(), true);
                    placedAt = System.currentTimeMillis();
                    placed.put(pos, placedAt);
                    if (ScaffoldModule.fastScaffold.ticks == -1) {
                        ScaffoldModule.fastScaffold.ticks = 0;
                    }
                    return;
                }
            }
            ScaffoldModule.fastScaffold.ticks = -1;
        }
        if (multiPlace != MultiPlace.Disabled && itemStack.field_77994_a > 0
                && (TowerModule.towering || fastScaffold.canFastScaffold())
                && ScaffoldModule.placeExtra(itemStack) && multiPlace == MultiPlace._2_extra && itemStack.field_77994_a > 0) {
            ScaffoldModule.placeExtra(itemStack);
        }
    }

    private static boolean canPlaceAgainst(BlockPos pos) {
        if (!placed.isEmpty() && !placed.containsKey(pos) && ScaffoldModule.sincePlace() < 250L) {
            boolean near = false;
            for (Map.Entry<BlockPos, Long> entry : placed.entrySet()) {
                if (!(ScaffoldModule.mc.field_71439_g.func_174818_b(entry.getKey()) < 12.0)) {
                    continue;
                }
                near = true;
                break;
            }
            if (near) {
                return false;
            }
        }
        return !BlockUtils.isReplaceable(pos) && !BlockUtils.isInteractable(BlockUtils.getBlock(pos));
    }

    private static void postPlayerInput() {
        if (sneakQueued && ScaffoldModule.sincePlace() > 90L) {
            sneakQueued = false;
            PlayerUtils.setSneak(true);
        }
        if (jumpState == 1) {
            if (PlayerUtils.jumpKeyDown()) {
                PlayerUtils.setJump(false);
                jumpState = 2;
            } else {
                jumpState = 0;
            }
        } else if (jumpState == 2) {
            PlayerUtils.setJump(true);
            jumpState = 0;
        }
        if (fastScaffold == FastScaffold.Float_A || fastScaffold == FastScaffold.Float_B) {
            if (!fastScaffold.canFastScaffold() && ScaffoldModule.fastScaffold.state == 1) {
                ScaffoldModule.fastScaffold.state = 0;
            }
        } else if ((ScaffoldModule.fastScaffold.jump || ScaffoldModule.fastScaffold.keepY)
                && legitMotion.isToggled() && fastScaffold.canFastScaffold()
                && ScaffoldModule.mc.field_71439_g.field_70122_E && ScaffoldModule.fastScaffold.state == 0) {
            PlayerUtils.setJump(true);
        }
    }

    private static double boosted(double d) {
        d += ScaffoldModule.speedBonus();
        d += 1.0E-4 * Math.random();
        if (NoRotateModule.sinceSetback(500L)) {
            d *= PlayerUtils.speedLevel() > 0 ? 0.85 : 0.95;
        }
        return d;
    }

    private static void update() {
        if (showBlockCount.isToggled()) {
            ScaffoldModule.updateCount();
        }
        if (pausedTicks > 0 && --pausedTicks != 0) {
            ScaffoldModule.stop();
            return;
        }
        if (PacketUtils.sentCloseWindow || Overlay.screenOpen() || PlayerUtils.isAdventure()) {
            ScaffoldModule.stop();
            return;
        }
        if (autoSwap.isToggled()) {
            AutoSwapModule.swap(SwapSlot.Scaffold);
        }
        ItemStack itemStack = ScaffoldModule.mc.field_71439_g.field_71071_by.func_70301_a(ScaffoldModule.serverSlot(ScaffoldModule.mc.field_71439_g.field_71071_by.field_70461_c));
        if (!ItemUtils.isScaffoldBlock(itemStack)) {
            if (!autoSwap.isToggled() || AutoSwapModule.countBlocks() == 0) {
                ScaffoldModule.stop();
            }
            return;
        }
        long l = System.currentTimeMillis();
        if (!active) {
            startTick = ScaffoldModule.mc.field_71439_g.field_70173_aa;
            startedAt = l;
            startPitch = ScaffoldModule.mc.field_71439_g.field_70125_A;
            KeyUtils.release(ScaffoldModule.mc.field_71474_y.field_74312_F);
            KeyUtils.release(ScaffoldModule.mc.field_71474_y.field_74313_G);
            if (slowOnEnable.isToggled()) {
                ScaffoldModule.multiplyMotion(0.2, true);
            }
        }
        active = true;
        ScaffoldModule.fastScaffoldTick();
        if (LongJumpModule.throwTicks > 0) {
            delay = 0;
        } else if (delay > 0) {
            --delay;
            return;
        }
        if (!PacketUtils.noUseOrDig()) {
            return;
        }
        BlockPos below = BlockUtils.below(1.0);
        airBelowTicks = BlockUtils.isReplaceable(below) ? airBelowTicks + 1 : 0;
        BlockPos pos = ScaffoldModule.place(null, itemStack);
        if (pos != null) {
            if (!sneakEvery.isAtMin() && ++placedCount % (int) sneakEvery.getInput() == 0) {
                sneakQueued = true;
            }
            Irc.onScaffoldPlace();
            if (itemStack.field_77994_a > 0) {
                ScaffoldModule.afterPlace(pos, itemStack);
            }
        }
    }

    private static MovingObjectPosition aim(BlockPos pos, EnumFacing facing, float offset, float lastYaw) {
        float[] r = RotationUtils.searchBlockRotation(pos, facing, offset, precision, lastYaw, SafeWalkModule.scaffoldActive);
        if (r == null && rotation != Rotation.Perfect_Brute) {
            return null;
        }
        if (r != null) {
            aimYaw = r[0];
            aimPitch = r[1];
            if (ScaffoldModule.legitOn()) {
                aimYaw += (float) Legit.jitter(0.6);
                aimPitch += (float) Legit.jitter(0.35);
            }
        }
        if (rotation == Rotation.Smooth && lastPlaced != null && PlayerUtils.groundTicks <= 3L) {
            smoothLimit = ScaffoldModule.legitOn()
                    ? 12.0f + (float) (5.0 * Math.random())
                    : 35.0f + (float) (1.0 * Math.random());
            smoothAt = System.currentTimeMillis();
            float f3 = MathHelper.func_76142_g(aimYaw - lastYaw);
            if (Math.abs(f3) > smoothLimit) {
                return null;
            }
        }
        double reach = ScaffoldModule.mc.field_71442_b.func_78757_d();
        MovingObjectPosition hit = r == null ? null : PlayerUtils.rayTraceBlock(pos, null, reach, aimYaw, aimPitch);
        if (hit != null || rotation != Rotation.Perfect_Brute) {
            return hit;
        }
        float baseYaw = ScaffoldModule.mc.field_71439_g.field_70177_z;
        float movementYaw = PlayerUtils.movementAngle();
        float startYaw = PlayerUtils.isMoving() ? movementYaw - 180.0f : baseYaw;
        for (float p = 50.0f; p <= 90.0f; p += 0.1f) {
            MovingObjectPosition ht = PlayerUtils.rayTraceBlock(pos, null, reach, startYaw, p);
            if (ht == null || ht.field_178784_b != facing || !ht.func_178782_a().equals(pos)) {
                continue;
            }
            aimYaw = startYaw;
            aimPitch = p;
            return ht;
        }
        block1:
        for (int yawOffset = 0; yawOffset <= 180; yawOffset += yawOffset < 20 ? 1 : 2) {
            int yawDir = yawOffset == 0 ? 0 : -1;
            while (yawDir <= 1) {
                float candidateYaw = MathHelper.func_76142_g(startYaw + (float) (yawOffset * yawDir));
                block3:
                for (int pitchOffset = 0; pitchOffset <= 90; pitchOffset += pitchOffset < 20 ? 1 : 2) {
                    int pitchDir = pitchOffset == 0 ? 0 : -1;
                    while (pitchDir <= 1) {
                        float candidatePitch = pitchOffset * pitchDir;
                        MovingObjectPosition ht = PlayerUtils.rayTraceBlock(pos, null, reach, candidateYaw, candidatePitch);
                        if (ht != null && ht.field_178784_b == facing && ht.func_178782_a().equals(pos)) {
                            aimYaw = candidateYaw;
                            aimPitch = candidatePitch;
                            return ht;
                        }
                        if (pitchOffset == 0) {
                            continue block3;
                        }
                        pitchDir += 2;
                    }
                }
                if (yawOffset == 0) {
                    continue block1;
                }
                yawDir += 2;
            }
        }
        return null;
    }

    private static long sincePlace() {
        return Math.abs(System.currentTimeMillis() - placedAt);
    }

    public static boolean towerAllowed() {
        long l;
        return instance != null && instance.isEnabled() && tower.isToggled() && active && ((l = ScaffoldModule.sincePlace()) < 400L || l > 700L);
    }

    private static void preMotion(MotionEvent e) {
        boolean floatWasSet = FastScaffold.Float_A.state == 1 || FastScaffold.Float_B.state == 1;
        FastScaffold.Float_A.state = 0;
        FastScaffold.Float_B.state = 0;
        if (!fastScaffold.canFastScaffold()) {
            return;
        }
        if (fastScaffold == FastScaffold.Float_A) {
            if (e.y % 1.0 == 0.0 && ScaffoldModule.mc.field_71439_g.field_70181_x == -0.0784000015258789) {
                if (Hypixel.onHypixel()) {
                    e.y += 1.0E-13;
                }
                ScaffoldModule.fastScaffold.state = 1;
                if (PlayerUtils.isMoving() && !ScaffoldModule.mc.field_71439_g.func_70093_af() && !NoRotateModule.sinceSetback(3000L)) {
                    double d = ScaffoldModule.fastScaffold.sprint
                            ? 0.2 + PlayerUtils.perSpeedLevel(PlayerUtils.isDiagonal() ? 0.035 : 0.043)
                            : 0.23 + PlayerUtils.perSpeedLevel(PlayerUtils.isDiagonal() ? 0.042 : 0.05);
                    if (PlayerUtils.speedLevel() == 0 && PlayerUtils.isDiagonal()) {
                        d *= 0.87;
                    }
                    MoveUtils.strafe(d);
                    if (!ScaffoldModule.fastScaffold.sprint) {
                        ScaffoldModule.mc.field_71439_g.func_70031_b(true);
                        ScaffoldModule.mc.field_71439_g.func_174830_Y();
                    }
                }
            }
        } else if (fastScaffold == FastScaffold.Float_B) {
            if (e.y % 1.0 == 0.0 && ScaffoldModule.mc.field_71439_g.field_70181_x == -0.0784000015258789
                    && PlayerUtils.isMoving() && !ScaffoldModule.mc.field_71439_g.func_70093_af() && !NoRotateModule.sinceSetback(3000L)) {
                double d;
                if (!(floatWasSet || !PlayerUtils.isDiagonal() && PlayerUtils.isAirBelow())) {
                    if (Hypixel.onHypixel()) {
                        e.y += 0.001 + Double.parseDouble("0.0000" + PlayerUtils.idOffset());
                    }
                    ScaffoldModule.fastScaffold.state = 1;
                    d = 0.153;
                } else {
                    d = 0.245 + PlayerUtils.perSpeedLevel(0.025);
                }
                MoveUtils.strafe(d);
            }
        } else if ((ScaffoldModule.fastScaffold.jump || ScaffoldModule.fastScaffold.keepY)
                && ScaffoldModule.mc.field_71439_g.field_70122_E && (jumpFacingForward.isToggled() || floatWasSet)) {
            if (ScaffoldModule.fastScaffold.state == 1) {
                ScaffoldModule.fastScaffold.state = 2;
                double d = ScaffoldModule.fastScaffold.sprint && PlayerUtils.direction().forward ? 0.25 : (ScaffoldModule.fastScaffold.keepY ? 0.54 : 0.4);
                ScaffoldModule.jumpWith(d);
            }
            delay = legitTicks;
        }
    }

    private static float randomFloat(float a, float b) {
        return (float) ((double) a + (double) (b - a) * Math.random());
    }

    private static boolean legitOn() {
        return legit != null && legit.isToggled();
    }

    @Override
    public void onPreUpdate() {
        if (!this.isEnabled()) {
            return;
        }
        if (AutoBlockinModuleActive() || (xyz.nyxware.module.player.AutoBlockinModule.active)) {
            if (this.mode() == 1) {
                this.riseTelly.pause();
            } else {
                ScaffoldModule.stop();
            }
            return;
        }
        this.syncHeldBlock();
        int mv = this.syncMode();
        if (mv == 1) {
            this.riseTelly.update();
            return;
        }
        if (!this.nullCheck()) {
            ScaffoldModule.clearState();
            return;
        }
        if (sessionPlayer != ScaffoldModule.mc.field_71439_g) {
            this.onEnable();
        }
        this.guiUpdate();
        ScaffoldModule.update();
        if (this.spoofedSlot() != -1 && originalSlot != ScaffoldModule.mc.field_71439_g.field_71071_by.field_70461_c) {
            // keep the visible hotbar slot while spoofing
        }
    }

    private static boolean AutoBlockinModuleActive() {
        return xyz.nyxware.module.player.AutoBlockinModule.active;
    }

    @Override
    public float[] getRotations(float yaw, float pitch) {
        if (this.mode() == 1) {
            return this.riseTelly.getRotations();
        }
        return ScaffoldModule.rotations(yaw, pitch);
    }

    @Override
    public void onPostPlayerInputAlways() {
        if (this.mode() == 1) {
            if (this.isEnabled()) {
                this.riseTelly.input();
                this.riseTelly.correctMovement();
            }
            return;
        }
        if (!this.nullCheck()) {
            ScaffoldModule.clearState();
            return;
        }
        if (this.isEnabled()) {
            if (sessionPlayer != ScaffoldModule.mc.field_71439_g) {
                this.onEnable();
            }
            this.guiUpdate();
            ScaffoldModule.postPlayerInput();
        } else if (jumpState != 0) {
            ScaffoldModule.postPlayerInput();
        }
    }

    @Override
    public void onPreMotion(MotionEvent e) {
        if (this.mode() == 1) {
            if (this.isEnabled()) {
                this.riseTelly.motion();
                e.sprinting = ScaffoldModule.mc.field_71439_g.func_70051_ag();
            }
            return;
        }
        if (!this.isEnabled() || !this.nullCheck() || sessionPlayer != ScaffoldModule.mc.field_71439_g) {
            return;
        }
        ScaffoldModule.preMotion(e);
        lastPlayerYaw = ScaffoldModule.mc.field_71439_g.field_70177_z;
        if (!active) {
            return;
        }
        if (!this.canSprint()) {
            ScaffoldModule.mc.field_71439_g.func_70031_b(false);
            e.sprinting = false;
        } else {
            e.sprinting = ScaffoldModule.mc.field_71439_g.func_70051_ag();
        }
    }

    @Override
    public boolean onSendPacket(Packet<?> packet) {
        if (this.mode() == 1) {
            this.riseTelly.sent(packet);
        }
        return true;
    }

    @Override
    public boolean onReceivePacket(Packet packet, net.minecraft.network.INetHandler handler) {
        if (!this.nullCheck()) {
            return true;
        }
        if (packet instanceof S08PacketPlayerPosLook) {
            if (this.isEnabled() && this.mode() == 1) {
                this.riseTelly.setback();
            }
        }
        if (this.mode() == 1) {
            return true;
        }
        if (active && cancelKnockback.isToggled() && (TowerModule.towering || PlayerUtils.isMoving())
                && (packet instanceof S27PacketExplosion || packet instanceof S12PacketEntityVelocity
                && ((S12PacketEntityVelocity) packet).func_149412_c() == ScaffoldModule.mc.field_71439_g.func_145782_y())) {
            return false;
        }
        return true;
    }

    public boolean isAlwaysSprinting() {
        if (this.mode() == 1) {
            return false;
        }
        Module sprint = ModuleManager.get("Sprint");
        return active && this.isEnabled() && this.canSprint() && fastScaffold.canFastScaffold()
                && ScaffoldModule.fastScaffold.sprint
                && (ScaffoldModule.mc.field_71474_y.field_151444_V.func_151470_d() || sprint != null && sprint.isEnabled());
    }

    public boolean canSprint() {
        if (this.mode() == 1) {
            return true;
        }
        return !active || !this.isEnabled() || TowerModule.vanillaTowering() || !TowerModule.towering && fastScaffold.canSprint();
    }

    public boolean requestsLegitSprint() {
        return this.isEnabled() && this.mode() == 1 && this.riseTelly.active();
    }

    public static boolean canSafeWalk() {
        if (instance != null && instance.isEnabled() && instance.mode() == 1) {
            return instance.riseTelly.safeWalk();
        }
        return instance != null && instance.isEnabled() && instance.nullCheck() && PlayerUtils.isAirBelow()
                && (!TowerModule.towering || !TowerModule.disableSafewalk.isToggled()) && ScaffoldModule.stopOnEdge();
    }

    @Override
    public boolean allowsSafeWalk() {
        return ScaffoldModule.canSafeWalk();
    }

    @Override
    public int spoofedSlot() {
        if (this.mode() == 1) {
            return -1;
        }
        return this.isEnabled() && active && autoSwap.isToggled() && spoofItem.isToggled() && hasSwapped ? originalSlot : -1;
    }

    private static void rememberSlot() {
        if (originalSlot == -1 && ScaffoldModule.mc.field_71439_g != null) {
            originalSlot = ScaffoldModule.mc.field_71439_g.field_71071_by.field_70461_c;
        }
    }

    private static void restoreSlot() {
        if (hasSwapped && originalSlot != -1 && ScaffoldModule.mc.field_71439_g != null && autoSwap.isToggled() && ScaffoldModule.mc.field_71462_r == null) {
            AutoSwapModule.restore(SwapSlot.Scaffold, true);
        }
        hasSwapped = false;
        originalSlot = -1;
    }

    private static int countBlocks() {
        int count = 0;
        if (ScaffoldModule.mc.field_71439_g != null) {
            for (int i = 0; i < 9; ++i) {
                ItemStack stack = ScaffoldModule.mc.field_71439_g.field_71071_by.func_70301_a(i);
                if (!ItemUtils.isScaffoldBlock(stack)) {
                    continue;
                }
                count += stack.field_77994_a;
            }
        }
        return count;
    }

    public int getTotalBlocks() {
        if (this.mode() == 1) {
            return this.riseTelly.totalBlocks();
        }
        return ScaffoldModule.countBlocks();
    }

    private int syncMode() {
        int selected = this.mode();
        if (this.activeMode != selected) {
            if (this.activeMode == 1) {
                this.riseTelly.disable();
            } else {
                if (hasSwapped && originalSlot >= 0 && this.nullCheck() && sessionPlayer == ScaffoldModule.mc.field_71439_g && autoSwap.isToggled()) {
                    AutoSwapModule.restore(SwapSlot.Scaffold, true);
                }
                this.disableClassic();
            }
            ScaffoldModule.clearState();
            this.activeMode = selected;
            if (selected == 1) {
                this.riseTelly.enable();
            } else {
                this.enableClassic();
            }
        }
        return selected;
    }

    public static int serverSlot(int original) {
        ScaffoldModule scaffold = instance;
        if (scaffold == null || !scaffold.isEnabled() || !scaffold.nullCheck()) {
            return original;
        }
        if (ScaffoldModule.mc.func_152345_ab()) {
            scaffold.refreshHeldBlock();
        }
        int slot = scaffold.heldBlockSlot;
        return slot >= 0 && scaffold.heldSlotPlayer == ScaffoldModule.mc.field_71439_g && scaffold.heldSlotWorld == ScaffoldModule.mc.field_71441_e ? slot : original;
    }

    private boolean usableBlock(ItemStack stack) {
        if (this.mode() == 1) {
            return RiseTellyScaffold.usable(stack);
        }
        return ItemUtils.isScaffoldBlock(stack);
    }

    private void refreshHeldBlock() {
        if (!this.isEnabled() || !this.nullCheck() || ScaffoldModule.mc.field_71442_b == null || ScaffoldModule.mc.field_71442_b.func_178887_k()) {
            this.heldBlockSlot = -1;
            this.heldBlockCount = 0;
            this.heldSlotPlayer = null;
            this.heldSlotWorld = null;
            return;
        }
        int visible = ScaffoldModule.mc.field_71439_g.field_71071_by.field_70461_c;
        int retained = this.heldSlotPlayer == ScaffoldModule.mc.field_71439_g && this.heldSlotWorld == ScaffoldModule.mc.field_71441_e ? this.heldBlockSlot : -1;
        int selected = -1;
        if (this.mode() == 1) {
            selected = RiseTellyScaffold.selectBlockSlot(ScaffoldModule.mc.field_71439_g.field_71071_by, visible, retained, this.heldBlockCount);
        } else if (this.usableBlock(ScaffoldModule.mc.field_71439_g.field_71071_by.func_70301_a(visible))) {
            selected = visible;
        } else if (retained >= 0 && this.usableBlock(ScaffoldModule.mc.field_71439_g.field_71071_by.func_70301_a(retained))) {
            selected = retained;
        } else {
            int largest = 0;
            for (int slot = 0; slot < 9; ++slot) {
                ItemStack stack = ScaffoldModule.mc.field_71439_g.field_71071_by.func_70301_a(slot);
                if (!this.usableBlock(stack) || stack.field_77994_a <= largest) {
                    continue;
                }
                selected = slot;
                largest = stack.field_77994_a;
            }
        }
        this.heldBlockCount = selected >= 0 ? ScaffoldModule.mc.field_71439_g.field_71071_by.func_70301_a(selected).field_77994_a : 0;
        this.heldSlotPlayer = ScaffoldModule.mc.field_71439_g;
        this.heldSlotWorld = ScaffoldModule.mc.field_71441_e;
        this.heldBlockSlot = selected;
    }

    private void syncHeldBlock() {
        this.refreshHeldBlock();
        if (this.nullCheck() && ScaffoldModule.mc.field_71442_b != null) {
            PlayerUtils.syncCurrentPlayItem();
        }
    }

    private void releaseHeldBlock(boolean sync) {
        this.heldBlockSlot = -1;
        this.heldBlockCount = 0;
        this.heldSlotPlayer = null;
        this.heldSlotWorld = null;
        if (sync && this.nullCheck() && ScaffoldModule.mc.field_71442_b != null) {
            PlayerUtils.syncCurrentPlayItem();
        }
    }

    public boolean isControllingUse() {
        if (!this.isEnabled()) {
            return false;
        }
        if (this.mode() == 1) {
            return this.riseTelly.active();
        }
        return active;
    }

    void renderRiseCount(int blocks) {
        countText = blocks + " blocks";
        if (showBlockCount == null || !showBlockCount.isToggled() || countText == null) {
            return;
        }
        float x = (float) RenderUtils.scaledWidth / 2.0f + 11.0f;
        float y = (float) RenderUtils.scaledHeight / 2.0f - 3.0f;
        GlStateManager.func_179147_l();
        GlStateManager.func_179120_a(770, 771, 1, 0);
        ScaffoldModule.mc.field_71466_p.func_175065_a(countText, x, y, RenderUtils.withAlpha(-1, 240), true);
        GlStateManager.func_179084_k();
    }

    private static void releaseKey(net.minecraft.client.settings.KeyBinding binding) {
        KeyUtils.release(binding);
    }

    public static void markPlaced(BlockPos pos) {
        placedAt = System.currentTimeMillis();
        placed.put(pos, placedAt);
    }

    public static void renderCount() {
        int alpha;
        long l;
        if (showBlockCount == null || !showBlockCount.isToggled() || countText == null || AutoBlockinModule.percentText != null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (active) {
            l = now - startedAt;
            alpha = l < 125L ? (int) ((float) l / 125.0f * 240.0f) : 240;
        } else {
            l = now - stoppedAt;
            if (l < 125L) {
                alpha = (int) (240.0f - (float) l / 125.0f * 240.0f);
            } else {
                alpha = 0;
                countText = null;
            }
        }
        if (alpha > 0) {
            float x = (float) RenderUtils.scaledWidth / 2.0f + 11.0f;
            float y = (float) RenderUtils.scaledHeight / 2.0f - 3.0f;
            GlStateManager.func_179147_l();
            GlStateManager.func_179120_a(770, 771, 1, 0);
            ScaffoldModule.mc.field_71466_p.func_175065_a(countText, x, y, RenderUtils.withAlpha(-1, RenderUtils.clampAlpha(alpha)), true);
            GlStateManager.func_179084_k();
        }
    }

    private static void clearState() {
        active = false;
        fastEnabled = false;
        rightHeld = false;
        disablingModule = false;
        keptY = -1;
        speedKeptY = false;
        lastPlaced = null;
        aimPitch = 100.0f;
        placedCount = 0;
        pausedTicks = 0;
        airBelowTicks = 0;
        jumpState = 0;
        delay = 0;
        legitTicks = 0;
        stoppedAt = 0L;
        startedAt = 0L;
        placedAt = 0L;
        originalSlot = -1;
        smoothSnap = false;
        sneakQueued = false;
        hasSwapped = false;
        smoothYaw = null;
        sessionPlayer = null;
        countText = null;
        placed.clear();
        for (Rotation rotation : Rotation.values()) {
            rotation.onDisable();
        }
        for (FastScaffold fs : FastScaffold.values()) {
            fs.ticks = 0;
            fs.state = 0;
            fs.height = 0.0;
        }
        lastFastScaffold = FastScaffold.Disabled;
    }

    static {
        rotation = Rotation.Strict;
        fakeRotation = FakeRotation.None;
        fastScaffold = FastScaffold.Disabled;
        lastFastScaffold = FastScaffold.Disabled;
        multiPlace = MultiPlace.Disabled;
        precision = RotationUtils.Precision.High;
        theme = Theme.DEFAULT;
        keptY = -1;
        aimPitch = 100.0f;
        originalSlot = -1;
        SIDES = new EnumFacing[]{EnumFacing.EAST, EnumFacing.SOUTH, EnumFacing.NORTH, EnumFacing.WEST};
        SCRATCH = new BlockPos.MutableBlockPos();
    }

    public static enum MultiPlace {
        Disabled,
        _1_extra,
        _2_extra;
    }

    public static enum FastScaffold {
        Disabled(false, false, false),
        Vanilla(true, false, false),
        Constant_A(true, false, false),
        Constant_B(false, false, false),
        Float_A(true, false, false),
        Float_B(true, false, false),
        Jump_A(false, true, false),
        Jump_B(false, true, false),
        Jump_C(true, true, false),
        Jump_D(true, true, false),
        Keep_Y_A(false, false, true),
        Keep_Y_B(false, false, true),
        Side(true, false, false);

        public final boolean sprint;
        public final boolean jump;
        public final boolean keepY;
        public int state;
        public int ticks;
        public double height;

        private FastScaffold(boolean sprint, boolean jump, boolean keepY) {
            this.sprint = sprint;
            this.jump = jump;
            this.keepY = keepY;
        }

        public boolean canSprint() {
            if (!this.canFastScaffold()) {
                if (mc.field_71439_g.field_70173_aa == startTick && jumpState == 2) {
                    return false;
                }
                return SettingsModule.movementFix.isToggled();
            }
            if (legitMotion.isToggled() && (this.jump || this.keepY)) {
                return legitTicks > 0;
            }
            if (!this.sprint) {
                return false;
            }
            return this != Side || this.ticks != -1;
        }

        public void onEnable() {
            enableTick = mc.field_71439_g.field_70173_aa;
            this.state = 0;
            if (this == Float_A) {
                if (mc.field_71439_g.field_70122_E) {
                    this.ticks = 1;
                    delay = 1;
                    if (mc.field_71439_g.field_70181_x == -0.0784000015258789) {
                        PlayerUtils.jump();
                    }
                    keptY = (int) Math.floor(mc.field_71439_g.field_70163_u) - 1;
                }
            } else if (this == Jump_B || this == Jump_C) {
                this.height = 2.2;
            } else if (this == Jump_D) {
                this.height = 2.5;
            } else if (this == Side) {
                this.ticks = 4;
            }
        }

        public boolean canFastScaffold() {
            if (!active || this == Disabled) {
                return false;
            }
            if (TowerModule.towering || PlayerUtils.jumpKeyDown()) {
                return false;
            }
            if (this != Float_A) {
                if (!PlayerUtils.isMoving() || mc.field_71439_g.func_70093_af()) {
                    return false;
                }
                if (this.sprint && !this.jump && !PlayerUtils.direction().forward) {
                    return false;
                }
            }
            if (this == Side) {
                return !PlayerUtils.isDiagonal();
            }
            return true;
        }

        public void onDisable(boolean disabling) {
            if (this.jump || this.keepY) {
                keptY = -1;
            }
            if (this.jump && !disabling && !TowerModule.towering && TowerModule.slowedTicks.getInput() > 0.0) {
                MoveUtils.setSpeed(0.05);
            }
            if (this == Float_A) {
                if (disablingModule) {
                    if (mc.field_71439_g.field_70122_E && PlayerUtils.isAirBelow()) {
                        PlayerUtils.jump();
                    }
                    if (rotation != Rotation.Offset) {
                        ScaffoldModule.multiplyMotion(0.58, false);
                    }
                }
            } else if (this == Float_B && disablingModule) {
                ScaffoldModule.multiplyMotion(0.85, false);
            }
            this.ticks = 0;
        }
    }

    public static enum Rotation {
        None,
        Strict,
        Smooth,
        Simple,
        Lazy,
        Offset,
        Perfect_Brute;

        public float side;
        public float sideJitter;
        public float groundSide;

        public void onDisable() {
            this.groundSide = 0.0f;
            this.sideJitter = 0.0f;
            this.side = 0.0f;
        }
    }
}
