/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  net.minecraft.block.Block
 *  net.minecraft.client.Minecraft
 *  net.minecraft.client.gui.GuiChat
 *  net.minecraft.client.gui.GuiGameOver
 *  net.minecraft.client.settings.KeyBinding
 *  net.minecraft.entity.Entity
 *  net.minecraft.entity.EntityLivingBase
 *  net.minecraft.entity.player.EntityPlayer
 *  net.minecraft.entity.player.InventoryPlayer
 *  net.minecraft.entity.projectile.EntityLargeFireball
 *  net.minecraft.init.Items
 *  net.minecraft.item.EnumAction
 *  net.minecraft.item.Item
 *  net.minecraft.item.ItemStack
 *  net.minecraft.item.ItemSword
 *  net.minecraft.network.INetHandler
 *  net.minecraft.network.Packet
 *  net.minecraft.network.play.INetHandlerPlayClient
 *  net.minecraft.network.play.client.C02PacketUseEntity
 *  net.minecraft.network.play.client.C02PacketUseEntity$Action
 *  net.minecraft.network.play.client.C03PacketPlayer
 *  net.minecraft.network.play.client.C07PacketPlayerDigging
 *  net.minecraft.network.play.client.C07PacketPlayerDigging$Action
 *  net.minecraft.network.play.client.C08PacketPlayerBlockPlacement
 *  net.minecraft.network.play.client.C09PacketHeldItemChange
 *  net.minecraft.network.play.client.C0APacketAnimation
 *  net.minecraft.network.play.server.S01PacketJoinGame
 *  net.minecraft.network.play.server.S07PacketRespawn
 *  net.minecraft.network.play.server.S08PacketPlayerPosLook
 *  net.minecraft.network.play.server.S12PacketEntityVelocity
 *  net.minecraft.network.play.server.S2FPacketSetSlot
 *  net.minecraft.network.play.server.S30PacketWindowItems
 *  net.minecraft.network.play.server.S32PacketConfirmTransaction
 *  net.minecraft.util.BlockPos
 *  net.minecraft.util.EnumFacing
 *  net.minecraft.util.MathHelper
 *  net.minecraft.util.MovingObjectPosition
 *  net.minecraft.util.MovingObjectPosition$MovingObjectType
 *  net.minecraft.util.Vec3
 *  net.minecraftforge.client.event.MouseEvent
 *  net.minecraftforge.event.entity.EntityJoinWorldEvent
 *  net.minecraftforge.fml.common.eventhandler.SubscribeEvent
 *  net.minecraftforge.fml.common.gameevent.TickEvent$ClientTickEvent
 *  org.lwjgl.input.Mouse
 */
package xyz.nyxware.module.combat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiGameOver;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.projectile.EntityLargeFireball;
import net.minecraft.init.Items;
import net.minecraft.item.EnumAction;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.network.INetHandler;
import net.minecraft.network.Packet;
import net.minecraft.network.play.INetHandlerPlayClient;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.client.C07PacketPlayerDigging;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C09PacketHeldItemChange;
import net.minecraft.network.play.client.C0APacketAnimation;
import net.minecraft.network.play.server.S01PacketJoinGame;
import net.minecraft.network.play.server.S07PacketRespawn;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S30PacketWindowItems;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Mouse;
import xyz.nyxware.client.BotCheck;
import xyz.nyxware.client.Hypixel;
import xyz.nyxware.client.Irc;
import xyz.nyxware.client.Overlay;
import xyz.nyxware.client.TabTeam;
import xyz.nyxware.hook.Hooks;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.combat.AntiKnockbackModule;
import xyz.nyxware.module.combat.DisplaceModule;
import xyz.nyxware.module.combat.HitSelectModule;
import xyz.nyxware.module.movement.NoSlowModule;
import xyz.nyxware.module.player.AutoBlockinModule;
import xyz.nyxware.module.player.AutoLadderModule;
import xyz.nyxware.module.player.BedAuraModule;
import xyz.nyxware.module.player.ScaffoldModule;
import xyz.nyxware.module.render.DamageTagsModule;
import xyz.nyxware.module.render.TargetHudModule;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.module.world.AntiBotModule;
import xyz.nyxware.util.Animation;
import xyz.nyxware.util.BlockUtils;
import xyz.nyxware.util.ClickUtils;
import xyz.nyxware.util.ItemUtils;
import xyz.nyxware.util.KeyUtils;
import xyz.nyxware.util.MathUtils;
import xyz.nyxware.util.PacketUtils;
import xyz.nyxware.util.PlayerUtils;
import xyz.nyxware.util.RotationManager;
import xyz.nyxware.util.RotationUtils;
import xyz.nyxware.util.Strings;

public class KillAuraModule
extends Module {
    public static KillAuraModule instance;
    public static SliderSetting aps;
    public static SliderSetting attackOnDamage;
    public static SliderSetting autoBlockSetting;
    public static SliderSetting autoBlockAps;
    public static SliderSetting autoBlockLag;
    public static SliderSetting fov;
    public static SliderSetting attackRangeSetting;
    public static SliderSetting swingRangeSetting;
    public static SliderSetting blockRangeSetting;
    public static SliderSetting rotationSetting;
    public static SliderSetting rotationSmoothing;
    public static SliderSetting sortSetting;
    public static SliderSetting switchDelay;
    public static SliderSetting targets;
    public static SliderSetting teammateDetect;
    public static ButtonSetting aimInvis;
    public static ButtonSetting attackFireballs;
    public static ButtonSetting attackMobs;
    public static ButtonSetting attackPlayers;
    public static ButtonSetting disableInInventory;
    public static ButtonSetting disableWhileBlocking;
    public static ButtonSetting disableWhileMining;
    public static ButtonSetting disableSprintMidair;
    public static ButtonSetting hitThroughBlocks;
    public static ButtonSetting ignoreTeammates;
    public static ButtonSetting manualBlock;
    public static ButtonSetting prioritizeEnemies;
    public static ButtonSetting requireMouseDown;
    public static ButtonSetting silentSwingWhileBlocking;
    public static ButtonSetting weaponOnly;
    public static ButtonSetting unblockOnKnockback;
    public static SliderSetting unblockTicks;
    public static ButtonSetting legit;
    private static volatile boolean knockbackArrived;
    private static int unblockLeft;
    public static AutoBlock autoBlock;
    public static Rotation rotation;
    public static Sort sort;
    public static Target target;
    private static Target previousTarget;
    public static boolean fakeBlocking;
    public static boolean serverBlocking;
    public static boolean resyncSlot;
    public static boolean slowedThisTick;
    public static boolean disabled;
    public static int blockState;
    public static double attackRange;
    public static double swingRange;
    public static double blockRange;
    public static double scanRangeSq;
    public static double currentAps;
    private static final Timer attackTimer;
    private static long attackDelay;
    private static boolean attackQueued;
    private static int forcedAttacks;
    private static int noAttackTicks;
    private static int badSwapTicks;
    private static boolean inSwingRange;
    private static float[] rotations;
    private static boolean manualBlockHit;
    private static boolean sendingOwnRelease;
    private static boolean ownReleaseSent;
    private static boolean skipSmoothing;
    private static boolean returning;
    private static float lastClientYaw;
    private static float lastClientPitch;
    private static float lastAimYaw;
    private static float lastAimPitch;
    private static boolean hasLastAim;
    private static Vec3 aimPoint;
    private static final HashMap<Integer, Vec3> aimPoints;
    private static final HashMap<UUID, Long> switchTimes;
    private static final List<Packet<?>> held;
    private static boolean lagging;
    private static volatile boolean lagNewHolding;
    private static boolean lagNewActive;
    private static boolean lagNewNoAttack;
    private static boolean lagNewActed;
    private static boolean lagNewHit;
    private static boolean lagNewAttackTick;
    private static boolean lagNewTimeout;
    private static int lagNewStage;
    private static long lagNewFlushedAt;
    private static boolean lagNewExitPending;
    private static boolean lagNewFinishExit;
    private static final List<Packet<?>> lagNewInbound;
    private static volatile boolean lagNewInboundHold;
    private static INetHandler lagNewInboundHandler;
    private static long lagNewInboundSince;
    private static int lagAccumulator;
    private static double dualAccumulator;
    private static int dualSwaps;
    private static boolean attackedThisTick;
    private static boolean attacking;
    private static boolean pendingAttack;
    private static Entity pendingEntity;
    private static boolean pendingSilent;
    private static boolean interacting;
    private static boolean releasing;
    private static boolean droppedDig;
    private static boolean passedRightClick;
    private static long damageBlockAt;
    private static int enabledTick;
    private static int unused107101;
    private static boolean unused107108;
    public static boolean bedAuraRotated;
    private static long hudSince;
    private static Animation hudFade;
    private static String hudName;
    private static float hudHealth;
    private static double hudRatio;
    private static final long HUD_HOLD = 250L;
    private static final long HUD_FADE = 400L;
    private static final Item[] FREE_SKIP;

    public KillAuraModule(int key) {
        super("KillAura", Category.combat, key);
        instance = this;
        this.queueAfterDisable = true;
        this.lite = true;
    }

    private static Minecraft mc() {
        return Minecraft.func_71410_x();
    }

    @Override
    public void link() {
        aps = (SliderSetting)ModuleManager.setting(this, "APS");
        attackOnDamage = (SliderSetting)ModuleManager.setting(this, "Attack on damage");
        autoBlockSetting = (SliderSetting)ModuleManager.setting(this, "AutoBlock");
        autoBlockAps = (SliderSetting)ModuleManager.setting(this, "AutoBlock APS");
        autoBlockLag = (SliderSetting)ModuleManager.setting(this, "AutoBlock lag");
        fov = (SliderSetting)ModuleManager.setting(this, "FOV");
        attackRangeSetting = (SliderSetting)ModuleManager.setting(this, "Range (attack)");
        swingRangeSetting = (SliderSetting)ModuleManager.setting(this, "Range (swing)");
        blockRangeSetting = (SliderSetting)ModuleManager.setting(this, "Range (block)");
        rotationSetting = (SliderSetting)ModuleManager.setting(this, "Rotation mode");
        rotationSmoothing = (SliderSetting)ModuleManager.setting(this, "Rotation smoothing");
        sortSetting = (SliderSetting)ModuleManager.setting(this, "Sort mode");
        switchDelay = (SliderSetting)ModuleManager.setting(this, "Switch delay");
        targets = (SliderSetting)ModuleManager.setting(this, "Targets");
        teammateDetect = (SliderSetting)ModuleManager.setting(this, "Teammate detect");
        aimInvis = (ButtonSetting)ModuleManager.setting(this, "Aim invis");
        attackFireballs = (ButtonSetting)ModuleManager.setting(this, "Attack fireballs");
        attackMobs = (ButtonSetting)ModuleManager.setting(this, "Attack mobs");
        attackPlayers = (ButtonSetting)ModuleManager.setting(this, "Attack players");
        disableInInventory = (ButtonSetting)ModuleManager.setting(this, "Disable in inventory");
        disableWhileBlocking = (ButtonSetting)ModuleManager.setting(this, "Disable while blocking");
        disableWhileMining = (ButtonSetting)ModuleManager.setting(this, "Disable while mining");
        disableSprintMidair = (ButtonSetting)ModuleManager.setting(this, "Disable sprint midair");
        hitThroughBlocks = (ButtonSetting)ModuleManager.setting(this, "Hit through blocks");
        ignoreTeammates = (ButtonSetting)ModuleManager.setting(this, "Ignore teammates");
        manualBlock = (ButtonSetting)ModuleManager.setting(this, "Manual block");
        prioritizeEnemies = (ButtonSetting)ModuleManager.setting(this, "Prioritize enemies");
        requireMouseDown = (ButtonSetting)ModuleManager.setting(this, "Require mouse down");
        silentSwingWhileBlocking = (ButtonSetting)ModuleManager.setting(this, "Silent swing while blocking");
        weaponOnly = (ButtonSetting)ModuleManager.setting(this, "Weapon only");
        unblockOnKnockback = (ButtonSetting)ModuleManager.setting(this, "Unblock on knockback");
        unblockTicks = (SliderSetting)ModuleManager.setting(this, "Unblock ticks");
        legit = (ButtonSetting) ModuleManager.setting(this, "Legit");
        this.guiUpdate();
    }

    @Override
    public Entity getTarget() {
        return target != null ? KillAuraModule.target.entity : null;
    }

    @Override
    public boolean isFakeBlocking() {
        return fakeBlocking;
    }

    @Override
    public boolean consumeSlotResync() {
        if (resyncSlot) {
            resyncSlot = false;
            return true;
        }
        return false;
    }

    @Override
    public float[] getRotations(float yaw, float pitch) {
        if (rotation == Rotation.None) {
            return null;
        }
        return KillAuraModule.takeRotations();
    }

    private static boolean reallyBlocking() {
        Minecraft mc = Minecraft.func_71410_x();
        return mc.field_71439_g.func_71039_bw() && mc.field_71439_g.func_71011_bu().func_77973_b().func_77661_b(mc.field_71439_g.func_71011_bu()) == EnumAction.BLOCK;
    }

    /**
     * True while AutoBlock holds a block that started on this tick.  The
     * attack waits one tick, so the server sees at least one full tick of
     * block between the C08 block start and the C07 release + attack.
     */
    private static boolean waitForAutoBlock() {
        return autoBlock == AutoBlock.Manual && AutoBlockModule.isBlocking()
                && !AutoBlockModule.blockReadyForRelease();
    }

    /** Releases the player's own sword block and sends the release packet now. */
    private static void releaseOwnBlock(Minecraft mc) {
        int key = mc.field_71474_y.field_74313_G.func_151463_i();
        KeyBinding.func_74510_a((int)key, (boolean)false);
        ownReleaseSent = false;
        if (mc.field_71442_b != null && mc.field_71439_g != null && mc.field_71439_g.func_71039_bw()) {
            sendingOwnRelease = true;
            try {
                mc.field_71442_b.func_78766_c(mc.field_71439_g);
            } finally {
                sendingOwnRelease = false;
            }
        }
        // Give the key back to the player.  When the player still holds right
        // click, vanilla starts the block again on the next tick, and the key
        // state matches the mouse so no second release packet goes out.
        KeyBinding.func_74510_a((int)key, (boolean)KeyUtils.isDown(key));
    }

    public static boolean preventsMining() {
        return instance != null && instance.isEnabled() && disableWhileMining != null && !disableWhileMining.isToggled() && target != null;
    }

    /**
     * BedWars chestplate team detection gives players without a chestplate a
     * foe verdict, because a team chestplate is what marks a real player.
     * Such players (bots, NPCs) must not be attacked.  Skip them the same way
     * as a teammate when that mode is selected.
     */
    private static boolean noChestplate(EntityPlayer player) {
        return teammateDetect != null && teammateDetect.getInput() >= 0.5
                && player.func_71124_b(2) == null;
    }

    public static boolean hasTarget() {
        return KillAuraModule.exists(target);
    }

    private static boolean exists(Target t) {
        return t != null && t.exists();
    }

    private static boolean legitOn() {
        return legit != null && legit.isToggled();
    }

    private static boolean smoothingActive() {
        return !rotationSmoothing.isAtMin() || legitOn();
    }

    private static Class<?> hookCheckClass;
    private static boolean walkingHookPresent;

    /**
     * True when the EntityPlayerSP Mixin is active and sends the silent
     * rotation in the walking packet.  When the player class was loaded
     * before injection the hook is skipped, so TickDriver holds the aim
     * rotation on the player to put it in the walking packet instead.
     */
    public static boolean walkingHookPresent() {
        Minecraft mc = KillAuraModule.mc();
        if (mc == null || mc.field_71439_g == null) {
            return true;
        }
        Class<?> playerClass = mc.field_71439_g.getClass();
        if (playerClass != hookCheckClass) {
            boolean found = false;
            try {
                for (java.lang.reflect.Method method : playerClass.getDeclaredMethods()) {
                    if (method.getName().contains("onUpdateWalkingPlayer")) {
                        found = true;
                        break;
                    }
                }
            } catch (Throwable ignored) {
                found = true;
            }
            walkingHookPresent = found;
            hookCheckClass = playerClass;
        }
        return walkingHookPresent;
    }

    private static boolean smoothReturn() {
        Minecraft mc = KillAuraModule.mc();
        if (!(smoothingActive() || mc.field_71476_x != null && mc.field_71476_x.field_72313_a != MovingObjectPosition.MovingObjectType.MISS || ScaffoldModule.active || AutoBlockinModule.active || AutoLadderModule.target != null || BedAuraModule.target != null)) {
            Item item;
            ItemStack itemStack = mc.field_71439_g.func_70694_bm();
            Item item2 = item = itemStack == null ? null : itemStack.func_77973_b();
            if (item != null) {
                if (item == Items.field_151112_aM || item == Items.field_151031_f) {
                    return false;
                }
                if (ItemUtils.isThrowable(itemStack)) {
                    return false;
                }
            }
            float lastYaw = RotationManager.lastYaw;
            float lastPitch = RotationManager.lastPitch;
            float yaw = mc.field_71439_g.field_70177_z;
            float pitch = mc.field_71439_g.field_70125_A;
            float dYaw = Math.abs(MathHelper.func_76142_g((float)(yaw - lastClientYaw)));
            float dPitch = Math.abs(pitch - lastClientPitch);
            lastClientYaw = yaw;
            lastClientPitch = pitch;
            if (dYaw > 20.0f || dPitch > 8.0f) {
                return false;
            }
            rotations = new float[]{yaw, pitch};
            KillAuraModule.smooth(rotations, lastYaw, lastPitch, 1.5f);
            boolean still = Math.abs(MathHelper.func_76142_g((float)(rotations[0] - mc.field_71439_g.field_70177_z))) > 3.0f || Math.abs(rotations[1] - mc.field_71439_g.field_70125_A) > 3.0f;
            rotations = RotationUtils.fixSensitivity(rotations[0], rotations[1], lastYaw, lastPitch);
            return still;
        }
        return false;
    }

    public static void onRenderTick() {
        Module targetHud;
        Minecraft mc = KillAuraModule.mc();
        if (instance != null && instance.isEnabled() && currentAps > 0.0 && (attackTimer.passed(attackDelay) || previousTarget == null && target != null)) {
            boolean hold = false;
            if (target != null) {
                if (disableSprintMidair.isToggled() && !mc.field_71439_g.field_70122_E && mc.field_71439_g.func_70051_ag()) {
                    hold = true;
                } else if (autoBlock == AutoBlock.Dual && KillAuraModule.blockAllowed()) {
                    hold = true;
                }
            }
            if (!hold) {
                attackTimer.reset();
                KillAuraModule.setDelay(false);
                if (target != null) {
                    attackQueued = true;
                }
            }
        }
        if ((targetHud = ModuleManager.enabled("TargetHUD")) != null && TargetHudModule.mode != TargetHudModule.Mode.Disabled && hudSince != -1L) {
            double ratio;
            long age = System.currentTimeMillis() - hudSince;
            if (age >= 650L) {
                hudFade = null;
                hudSince = -1L;
                return;
            }
            if (age >= 250L && hudFade == null) {
                hudFade = new Animation(400.0f);
                hudFade.start();
            }
            if (!Overlay.canRender()) {
                return;
            }
            if (target == null) {
                ratio = hudRatio;
            } else {
                hudName = KillAuraModule.target.entity.func_145748_c_().func_150260_c();
                hudHealth = target.exists() ? target.health() : 0.0f;
                hudRatio = ratio = (double)Math.min(hudHealth / target.maxHealth(), 1.0f);
            }
            TargetHudModule.render(hudFade, hudName, hudHealth, ratio);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void release(boolean all) {
        if (held.isEmpty()) {
            return;
        }
        List<Packet<?>> list = held;
        synchronized (list) {
            for (Packet<?> packet : held) {
                if (packet instanceof C02PacketUseEntity) {
                    if (all) continue;
                    if (ModuleManager.enabled("Hit Select") != null) {
                        HitSelectModule.onUseEntity((C02PacketUseEntity)packet);
                    }
                } else if (all) {
                    if (packet instanceof C0APacketAnimation) continue;
                    if (packet instanceof C07PacketPlayerDigging && ((C07PacketPlayerDigging)packet).func_180762_c() == C07PacketPlayerDigging.Action.START_DESTROY_BLOCK) {
                        droppedDig = true;
                        continue;
                    }
                }
                PacketUtils.sendThroughLag(packet);
            }
        }
        held.clear();
    }

    private static void setDelay(boolean now) {
        if (now) {
            attackDelay = 0L;
            return;
        }
        if (legitOn()) {
            // Legit: real click timing with a random gap around the APS value
            // and an occasional short hesitation, like a human slow click.
            double factor = 0.86 + Math.random() * 0.30;
            if (Math.random() < 0.08) {
                factor += 0.12 + Math.random() * 0.22;
            }
            long delay = (long)(1000.0 / currentAps * factor);
            attackDelay = Math.max(35L, delay);
            return;
        }
        attackDelay = (long)(1000.0 / currentAps + (double)MathUtils.randomInt(-4, 4));
    }

    @Override
    public void onPostPlayerInput() {
        if (KillAuraModule.autoBlock.packet && serverBlocking) {
            boolean slow = true;
            if (autoBlock == AutoBlock.Dual && blockState != -1 && dualAccumulator + currentAps >= 20.0) {
                slow = false;
            }
            if (slow) {
                NoSlowModule.slowdown();
            }
        }
        if (slowedThisTick) {
            slowedThisTick = false;
        }
    }

    private static void smooth(float[] rot, float lastYaw, float lastPitch, float extra) {
        float maxYaw = 7.0f;
        float maxPitch = 3.0f;
        if (legitOn()) {
            // Legit: slower aim steps, closer to hand speed.
            maxYaw = 4.0f;
            maxPitch = 1.8f;
        }
        double smoothing = rotationSmoothing.getInput() + (double)extra;
        if (legitOn()) {
            // Legit: never snap the aim in one tick.
            smoothing = Math.max(2.5, smoothing);
        }
        float keep = (float)(1.0 - Math.min(9.9, smoothing) / 10.0);
        float dYaw = MathHelper.func_76142_g((float)(rot[0] - lastYaw));
        float aYaw = Math.abs(dYaw);
        float dPitch = rot[1] - lastPitch;
        float aPitch = Math.abs(dPitch);
        if (aYaw > maxYaw) {
            dYaw = Math.signum(dYaw) * ((aYaw - maxYaw) * keep + maxYaw);
        }
        if (aPitch > maxPitch) {
            dPitch = Math.signum(dPitch) * ((aPitch - maxPitch) * keep + maxPitch);
        }
        rot[0] = lastYaw + dYaw;
        rot[1] = lastPitch + dPitch;
    }

    public static void setBlocking(boolean block, boolean packet) {
        ItemStack itemStack;
        Minecraft mc = KillAuraModule.mc();
        if (packet ? (block || autoBlock != AutoBlock.Interact_C && autoBlock != AutoBlock.Interact_D) && ((itemStack = mc.field_71439_g.field_71071_by.func_70301_a(PacketUtils.serverSlot)) == null || !(itemStack.func_77973_b() instanceof ItemSword)) : block && !PlayerUtils.holdingSword()) {
            return;
        }
        if (packet) {
            if (block) {
                PacketUtils.send(new C08PacketPlayerBlockPlacement(mc.field_71439_g.func_70694_bm()));
            } else {
                releasing = true;
                PacketUtils.send(new C07PacketPlayerDigging(C07PacketPlayerDigging.Action.RELEASE_USE_ITEM, BlockPos.field_177992_a, EnumFacing.DOWN));
                releasing = false;
            }
            serverBlocking = fakeBlocking = block;
        } else {
            KeyBinding.func_74510_a((int)mc.field_71474_y.field_74313_G.func_151463_i(), (boolean)block);
        }
    }

    private static void releaseFlow(int state) {
        boolean inScreen;
        Minecraft mc = KillAuraModule.mc();
        boolean swap = false;
        boolean proceed = true;
        boolean unblock = false;
        if (state == 0 && KillAuraModule.autoBlock.lags) {
            if (autoBlock == AutoBlock.Interact_B || autoBlock == AutoBlock.Interact_C) {
                swap = true;
            } else {
                proceed = false;
            }
        }
        if (!(autoBlock != AutoBlock.Interact_B && autoBlock != AutoBlock.Interact_C || PlayerUtils.holdingSword() || swap)) {
            unblock = true;
            swap = true;
        }
        boolean bl = inScreen = disableInInventory.isToggled() && mc.field_71462_r != null;
        if (swap) {
            if (inScreen) {
                PlayerUtils.setSlot(PacketUtils.serverSlot, false);
            } else {
                PlayerUtils.sendSlot(mc.field_71439_g.field_71071_by.field_70461_c);
                if (unblock) {
                    KillAuraModule.setBlocking(false, true);
                }
            }
        } else if (proceed) {
            if (autoBlock == AutoBlock.Interact_B || autoBlock == AutoBlock.Interact_C) {
                if (inScreen) {
                    KillAuraModule.setBlocking(false, true);
                } else {
                    PlayerUtils.sendSlot(KillAuraModule.freeSlot());
                    if (autoBlock == AutoBlock.Interact_C) {
                        KillAuraModule.setBlocking(false, true);
                    }
                    resyncSlot = true;
                }
            } else {
                if (autoBlock == AutoBlock.Interact_D) {
                    KillAuraModule.swapAway();
                } else if (autoBlock == AutoBlock.Dual) {
                    int slot = PlayerUtils.currentSlot();
                    if (slot == PacketUtils.serverSlot) {
                        PlayerUtils.setSlot((slot + 1) % 9, true);
                        PlayerUtils.setSlot(slot, false);
                    } else {
                        PlayerUtils.sendSlot(slot);
                    }
                }
                KillAuraModule.setBlocking(false, true);
            }
        }
        slowedThisTick = true;
    }

    private static boolean dropSetSlot(S2FPacketSetSlot p) {
        Minecraft mc = KillAuraModule.mc();
        if (mc == null || mc.field_71439_g == null) {
            return false;
        }
        return target != null && Hypixel.skywars(2) && !Overlay.screenOpen() && mc.field_71439_g.field_71071_by.field_70461_c == p.func_149173_d() - 36 && PlayerUtils.holdingSword();
    }

    public static void forceAttacks(int n) {
        if (forcedAttacks < n) {
            forcedAttacks = n;
        }
    }

    @Override
    public void afterDisable() {
        if (blockState != -1) {
            KillAuraModule.releaseFlow(blockState);
        }
        blockState = -1;
        slowedThisTick = false;
        fakeBlocking = false;
        serverBlocking = false;
        disabled = true;
    }

    private static double hurtTime(EntityLivingBase e) {
        return e.field_70737_aN;
    }

    @Override
    public void onEnable() {
        disabled = false;
        hudFade = null;
        hudSince = -1L;
        Minecraft mc = KillAuraModule.mc();
        enabledTick = mc == null || mc.field_71439_g == null ? 0 : mc.field_71439_g.field_70173_aa;
    }

    @SubscribeEvent
    public void onJoin(EntityJoinWorldEvent e) {
        Minecraft client = KillAuraModule.mc();
        if (client == null || client.field_71439_g == null) {
            return;
        }
        if (e.entity == client.field_71439_g) {
            KillAuraModule.lagNewReset();
            KillAuraModule.setTarget(null);
            held.clear();
        }
    }

    public static boolean stopBlocking(boolean blocking) {
        if (blockState != -1) {
            KillAuraModule.releaseFlow(blockState);
            blockState = -1;
            serverBlocking = fakeBlocking = blocking;
            return true;
        }
        return false;
    }

    /**
     * Hooks.postMotion() only runs from the EntityPlayerSP Mixin.  When the
     * player class loaded before injection, TickDriver calls this once per
     * tick so Lock view, the built-in AutoBlock modes and lag handling still
     * run.
     */
    public static void tickPostMotionFallback() {
        if (KillAuraModule.instance != null && KillAuraModule.instance.isEnabled()
                && !KillAuraModule.walkingHookPresent()) {
            KillAuraModule.instance.onPostMotion();
        }
    }

    @Override
    public void onPostMotion() {
        Minecraft mc = KillAuraModule.mc();
        if (pendingAttack) {
            // Reached from Hooks.postMotion() (after the walking packet in the
            // hook path) or from TickDriver (after the vanilla walking packet
            // in the fallback path).
            pendingAttack = false;
            Entity entity = pendingEntity;
            pendingEntity = null;
            if (entity != null && target != null && KillAuraModule.target.entity == entity
                    && KillAuraModule.instance != null && KillAuraModule.instance.isEnabled()
                    && mc.field_71439_g != null && mc.field_71439_g.func_110143_aJ() > 0.0f) {
                // The walking packet with this tick's aim rotation is already
                // out.  Send the attack now, so the server does not check it
                // against the aim from the previous tick.
                KillAuraModule.sendAttack(entity, pendingSilent);
                KillAuraModule.lagNewAfterAttack();
                // The walking packet for this tick went out before the attack,
                // so its C03 reset of the sent flags came too early.  Reset
                // them now to keep the same flags as an onPreUpdate attack.
                PacketUtils.sentAttack = false;
                PacketUtils.sentSwing = false;
                PacketUtils.sentUseEntity = false;
            }
        }
        if (lagNewActive) {
            KillAuraModule.lagNewPost();
        }
        if (target != null) {
            if (inSwingRange && rotation == Rotation.Lock_view) {
                RotationUtils.setRotation(RotationManager.serverYaw, RotationManager.serverPitch);
            }
            if (KillAuraModule.blockAllowed() && !KillAuraModule.autoBlock.packet) {
                switch (autoBlock) {
                    case Vanilla: {
                        KillAuraModule.setBlocking(true, false);
                        break;
                    }
                    case Damage: {
                        if (System.currentTimeMillis() - damageBlockAt < 500L) {
                            KillAuraModule.setBlocking(true, false);
                            break;
                        }
                        if (KillAuraModule.rightDown()) break;
                        KillAuraModule.setBlocking(false, false);
                        break;
                    }
                    case Fake: {
                        fakeBlocking = true;
                        break;
                    }
                }
            }
        }
        if (KillAuraModule.autoBlock.packet && !passedRightClick && target == null && mc.field_71462_r == null && mc.field_71476_x != null && PlayerUtils.holdingSword() && KillAuraModule.rightDown()) {
            BlockPos pos;
            boolean pass;
            boolean bl = pass = mc.field_71476_x.field_72308_g != null && BotCheck.isBot(mc.field_71476_x.field_72308_g);
            if (!pass && (pos = mc.field_71476_x.func_178782_a()) != null && BlockUtils.isInteractable(BlockUtils.getBlock(pos))) {
                pass = true;
            }
            if (pass) {
                int key = mc.field_71474_y.field_74313_G.func_151463_i();
                KeyBinding.func_74510_a((int)key, (boolean)true);
                KeyBinding.func_74507_a((int)key);
                KeyBinding.func_74510_a((int)key, (boolean)false);
                passedRightClick = true;
            }
        }
        attackedThisTick = false;
    }

    private static void updateRotations() {
        Minecraft mc = KillAuraModule.mc();
        float lastYaw;
        float lastPitch;
        if (hasLastAim) {
            lastYaw = lastAimYaw;
            lastPitch = lastAimPitch;
        } else if (mc != null && mc.field_71439_g != null) {
            // Start smoothing from the player's current view.  RotationManager
            // .lastYaw only updates in the walking hook, which is missing when
            // the player class loaded before injection; there it stays 0 and
            // the aim never reaches the target.
            lastYaw = mc.field_71439_g.field_70177_z;
            lastPitch = mc.field_71439_g.field_70125_A;
        } else {
            lastYaw = RotationManager.lastYaw;
            lastPitch = RotationManager.lastPitch;
        }
        rotations = KillAuraModule.aim();
        if (smoothingActive()) {
            if (skipSmoothing) {
                skipSmoothing = false;
            } else {
                KillAuraModule.smooth(rotations, lastYaw, lastPitch, 0.0f);
            }
        }
        rotations = RotationUtils.fixSensitivity(rotations[0], rotations[1], lastYaw, lastPitch);
        lastAimYaw = rotations[0];
        lastAimPitch = rotations[1];
        hasLastAim = true;
    }

    private static double yawDifference(EntityLivingBase e) {
        return RotationUtils.absYawDifference((Entity)e, false);
    }

    public static void setTarget(Entity entity) {
        if (entity == null) {
            KillAuraModule.lagNewExit();
            switchTimes.clear();
            if (!lagNewActive) {
                if (target != null) {
                    if (KillAuraModule.autoBlock.packet && blockState != -1) {
                        KillAuraModule.releaseFlow(blockState);
                    }
                    fakeBlocking = false;
                } else if (autoBlock != AutoBlock.Manual && !Mouse.isButtonDown((int)1)) {
                    KillAuraModule.setBlocking(false, false);
                }
            }
            if (!lagNewActive) {
                serverBlocking = false;
            }
            inSwingRange = false;
            hasLastAim = false;
            if (blockState != -1 && !lagNewActive) {
                blockState = -1;
            }
            if (!hitThroughBlocks.isToggled()) {
                aimPoint = null;
                aimPoints.clear();
            }
        } else if (!hitThroughBlocks.isToggled()) {
            aimPoint = aimPoints.get(entity.func_145782_y());
        }
        previousTarget = target;
        if (target != null && KillAuraModule.target.entity == entity) {
            return;
        }
        target = entity != null ? new Target(entity) : null;
    }

    @Override
    public String getInfo() {
        if (rotation == Rotation.None) {
            return fov.getDisplay(false);
        }
        return rotationSetting.getDisplay(false);
    }

    @Override
    public void onDisable() {
        Minecraft client = KillAuraModule.mc();
        KillAuraModule.lagNewStop();
        if (autoBlock != AutoBlock.Manual && !KillAuraModule.rightDown()
                && client != null && client.field_71439_g != null
                && client.field_71439_g.func_71039_bw()) {
            KillAuraModule.setBlocking(false, false);
        }
        returning = false;
        attackedThisTick = false;
        pendingAttack = false;
        pendingEntity = null;
        droppedDig = false;
        skipSmoothing = false;
        unused107108 = false;
        bedAuraRotated = false;
        passedRightClick = false;
        inSwingRange = false;
        hasLastAim = false;
        attackQueued = false;
        previousTarget = null;
        target = null;
        manualBlockHit = false;
        sendingOwnRelease = false;
        ownReleaseSent = false;
        rotations = null;
        aimPoint = null;
        aimPoints.clear();
        switchTimes.clear();
        dualSwaps = 0;
        forcedAttacks = 0;
        unused107101 = 0;
        badSwapTicks = 0;
        noAttackTicks = 0;
        dualAccumulator = 0.0;
        damageBlockAt = 0L;
        attackDelay = 0L;
        KillAuraModule.release(true);
    }

    private static void updateAps() {
        double d;
        double d2 = d = aps.getInput();
        if (target != null && autoBlock == AutoBlock.Dual) {
            if (blockState == -1) {
                dualAccumulator = 20.0 - d;
            }
            dualAccumulator += d;
            if (dualAccumulator >= 20.0) {
                dualAccumulator -= 20.0;
                attackQueued = true;
            }
        }
        if (currentAps != d) {
            KillAuraModule.setDelay(true);
            currentAps = d;
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    @Override
    public boolean onSendPacket(Packet<?> packet) {
        Minecraft mc = KillAuraModule.mc();
        if (packet instanceof C09PacketHeldItemChange) {
            C09PacketHeldItemChange p9;
            if (KillAuraModule.autoBlock.packet && !PlayerUtils.sendingSlot) {
                ItemStack itemStack;
                p9 = (C09PacketHeldItemChange)packet;
                if (ItemUtils.isSword(mc.field_71439_g.field_71071_by.func_70301_a(p9.func_149614_c()))) {
                    KeyBinding.func_74510_a((int)mc.field_71474_y.field_74313_G.func_151463_i(), (boolean)false);
                    badSwapTicks = 1;
                } else if (KillAuraModule.rightDown() && !ScaffoldModule.active && (itemStack = mc.field_71439_g.field_71071_by.func_70301_a(PacketUtils.previousServerSlot)) != null && itemStack.func_77973_b() instanceof ItemSword) {
                    KeyBinding.func_74510_a((int)mc.field_71474_y.field_74313_G.func_151463_i(), (boolean)true);
                }
            }
        } else if (packet instanceof C08PacketPlayerBlockPlacement) {
            C08PacketPlayerBlockPlacement p8;
            // A new block starts, so a later release belongs to it.
            ownReleaseSent = false;
            if (badSwapTicks > 0) {
                PacketUtils.lastUse = 3;
                return false;
            }
            p8 = (C08PacketPlayerBlockPlacement)packet;
            if (ItemUtils.isSword(p8.func_149574_g())) {
                if (p8.func_149568_f() == 255) {
                    if (target != null && autoBlock == AutoBlock.Manual && target.exists() && !AutoBlockModule.isActive()) {
                        if (PacketUtils.sentAttack) {
                            return false;
                        }
                        Entity entity = KillAuraModule.target.entity;
                        boolean ok = true;
                        if (AntiKnockbackModule.disableAttackWhileDelay.isToggled() && AntiKnockbackModule.delayUntil.get() != 0L) {
                            ok = false;
                        } else if (HitSelectModule.holdForKillAura(entity)) {
                            ok = false;
                        } else if (!hitThroughBlocks.isToggled() && (aimPoint = RotationUtils.visiblePoint(entity)) == null) {
                            ok = false;
                        }
                        if (ok) {
                            float[] rot = KillAuraModule.aim();
                            MovingObjectPosition hit = BotCheck.rayTrace(entity, attackRange, mc.field_71439_g.field_70165_t, mc.field_71439_g.field_70163_u, mc.field_71439_g.field_70161_v, rot[0], rot[1]);
                            if (hit != null) {
                                // The C08 block starts with this click.  Let go
                                // of the use key now, so the next tick sends C07
                                // before the attack.  The attack then goes out
                                // after that tick's walking packet, with the
                                // fresh aim.  Sending it here would be an
                                // attack while blocking with stale aim.
                                KeyBinding.func_74510_a((int)mc.field_71474_y.field_74313_G.func_151463_i(), (boolean)false);
                                manualBlockHit = true;
                            } else if (PlayerUtils.rayHits(entity, rot[0], rot[1], swingRange)) {
                                PlayerUtils.swing(false, false);
                                ClickUtils.onAttackClick();
                            }
                        }
                    }
                } else {
                    Block block = BlockUtils.getBlock(p8.func_179724_a());
                    if (!BlockUtils.isInteractable(block)) {
                        return false;
                    }
                }
            }
        } else if (packet instanceof C07PacketPlayerDigging) {
            C07PacketPlayerDigging p7 = (C07PacketPlayerDigging)packet;
            if (p7.func_180762_c() == C07PacketPlayerDigging.Action.RELEASE_USE_ITEM) {
                if (!releasing && KillAuraModule.autoBlock.packet && PlayerUtils.holdingSword() && mc.field_71439_g.field_70173_aa != enabledTick) {
                    PacketUtils.lastUse = 0;
                    return false;
                }
                if (sendingOwnRelease) {
                    // KillAura released the player's own block for this attack.
                    ownReleaseSent = true;
                } else if (ownReleaseSent && KillAuraModule.autoBlock == AutoBlock.Manual) {
                    // Manual block: the attack already sent its release.  Drop
                    // the second release vanilla tries on the next tick.
                    PacketUtils.lastUse = 0;
                    return false;
                }
                if (!AutoBlockModule.allowReleasePacket()) {
                    // The attack already sent its release.  Drop the second
                    // release vanilla tries on the next tick.
                    PacketUtils.lastUse = 0;
                    return false;
                }
            } else if (droppedDig && (p7.func_180762_c() == C07PacketPlayerDigging.Action.ABORT_DESTROY_BLOCK || p7.func_180762_c() == C07PacketPlayerDigging.Action.STOP_DESTROY_BLOCK)) {
                droppedDig = false;
                return false;
            }
        } else if (packet instanceof C02PacketUseEntity) {
            C02PacketUseEntity p2 = (C02PacketUseEntity)packet;
            if (target == null) {
                if (KillAuraModule.autoBlock.packet && !interacting && blockState == -1 && badSwapTicks > 0 && p2.func_149565_c() != C02PacketUseEntity.Action.ATTACK) {
                    return false;
                }
            } else if (KillAuraModule.autoBlock.packet) {
                if (p2.func_149565_c() == C02PacketUseEntity.Action.ATTACK) {
                    if (!attacking) {
                        return false;
                    }
                } else if (!KillAuraModule.autoBlock.interacts) {
                    badSwapTicks = 1;
                    return false;
                }
            } else if (!(autoBlock != AutoBlock.Manual || interacting || p2.func_149565_c() != C02PacketUseEntity.Action.INTERACT_AT && p2.func_149565_c() != C02PacketUseEntity.Action.INTERACT)) {
                return false;
            }
        }
        if (lagNewHolding && !mc.func_71356_B()) {
            List<Packet<?>> list = held;
            synchronized (list) {
                held.add(packet);
            }
            return false;
        }
        if (!(!KillAuraModule.autoBlock.lags || mc.func_71356_B() || !lagging && held.isEmpty() || blockState != -1 && packet instanceof C08PacketPlayerBlockPlacement && packet != PacketUtils.sending)) {
            switch (blockState) {
                case -1: {
                    if (packet instanceof C03PacketPlayer) {
                        KillAuraModule.release(true);
                        lagging = false;
                    } else if (!held.isEmpty()) {
                        held.add(packet);
                        return false;
                    }
                    return true;
                }
                case 1: {
                    held.add(packet);
                    if (packet instanceof C03PacketPlayer) {
                        KillAuraModule.release(false);
                    }
                    return false;
                }
            }
            held.add(packet);
            if (!lagging && packet instanceof C03PacketPlayer) {
                KillAuraModule.release(true);
            }
            return false;
        }
        return true;
    }

    private static void swapAway() {
        PlayerUtils.sendSlot(KillAuraModule.freeSlot());
        PlayerUtils.sendSlot(PlayerUtils.currentSlot());
    }

    private static float[] aim() {
        if (aimPoint != null) {
            return RotationUtils.toVec(aimPoint);
        }
        return RotationUtils.toEntityBox(KillAuraModule.target.entity);
    }

    @Override
    public boolean allowHeldItemPacket() {
        return !KillAuraModule.autoBlock.packet || PacketUtils.slotChangesPost <= 1 || PacketUtils.slotPost != PacketUtils.previousSlotPost;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent e) {
        Minecraft mc = KillAuraModule.mc();
        if (KillAuraModule.autoBlock.lags && blockState != -1 && (mc.field_71441_e == null || mc.field_71462_r instanceof GuiGameOver)) {
            blockState = -1;
            held.clear();
        }
    }

    private static void findTarget() {
        Minecraft mc = KillAuraModule.mc();
        if (mc.field_71439_g == null || mc.field_71439_g.func_110143_aJ() <= 0.0f) {
            KillAuraModule.setTarget(null);
            return;
        }
        if (disableInInventory.isToggled() && (PacketUtils.sentCloseWindow || Overlay.screenOpen())) {
            KillAuraModule.setTarget(null);
            fakeBlocking = false;
            return;
        }
        if (weaponOnly.isToggled() && !PlayerUtils.holdingWeapon()) {
            KillAuraModule.setTarget(null);
            fakeBlocking = false;
            return;
        }
        if (requireMouseDown.isToggled() && (!Mouse.isButtonDown((int)0) || Overlay.ownScreen() || mc.field_71462_r instanceof GuiChat)) {
            KillAuraModule.setTarget(null);
            return;
        }
        if (disableWhileMining.isToggled() && Mouse.isButtonDown((int)0) && mc.field_71476_x != null && mc.field_71476_x.field_72313_a == MovingObjectPosition.MovingObjectType.BLOCK) {
            KillAuraModule.setTarget(null);
            return;
        }
        if (AutoBlockinModule.active || AutoLadderModule.target != null) {
            KillAuraModule.setTarget(null);
            return;
        }
        if (ScaffoldModule.active && ScaffoldModule.autoSwap.isToggled() && PacketUtils.slotPost != mc.field_71439_g.field_71071_by.field_70461_c) {
            KillAuraModule.setTarget(null);
            return;
        }
        boolean enemiesOnly = false;
        boolean fireballs = attackFireballs.isToggled() && Math.abs(System.currentTimeMillis() - PlayerUtils.lastFireball) > 700L;
        double nearest = -1.0;
        double nearestFireball = -1.0;
        EntityLivingBase nearestEntity = null;
        ArrayList<EntityLivingBase> list = new ArrayList<EntityLivingBase>();
        HashSet<UUID> seen = new HashSet<UUID>();
        Entity fireball = null;
        for (Entity entity : mc.field_71441_e.field_72996_f) {
            EntityPlayer p;
            double d;
            boolean player;
            if (!(entity instanceof EntityLivingBase)) {
                if (!fireballs || !(entity instanceof EntityLargeFireball)) continue;
                double d3 = mc.field_71439_g.func_70068_e(entity);
                if (d3 > scanRangeSq || fov.isNotDefault() && !PlayerUtils.inFov((float)fov.getInput(), entity) || !PlayerUtils.rayHits(entity, swingRange) || !RotationUtils.canSee(entity) || nearestFireball != -1.0 && !(nearestFireball > d3)) continue;
                nearestFireball = d3;
                fireball = entity;
                continue;
            }
            EntityLivingBase living = (EntityLivingBase)entity;
            if (living == mc.field_71439_g || living.field_70725_aQ != 0 || !aimInvis.isToggled() && PlayerUtils.isInvisibleUnarmoured(living) || AntiBotModule.ignored((Entity)living) || !((player = living instanceof EntityPlayer) ? attackPlayers.isToggled() : attackMobs.isToggled() && DamageTagsModule.isMob((Entity)living) && !Hypixel.sameTeam(living)) || seen.contains(living.func_110124_au()) || (d = mc.field_71439_g.func_70068_e((Entity)living)) > scanRangeSq || fov.isNotDefault() && !PlayerUtils.inFov((float)fov.getInput(), (Entity)living) || player && (PlayerUtils.isFriend(p = (EntityPlayer)living) || BotCheck.isBot((Entity)p) || ignoreTeammates.isToggled() && (TabTeam.isTeammate(p) || KillAuraModule.noChestplate(p)))) continue;
            if (!hitThroughBlocks.isToggled()) {
                Vec3 point = RotationUtils.visiblePoint((Entity)living);
                if (point == null) continue;
                aimPoints.put(living.func_145782_y(), point);
            }
            seen.add(living.func_110124_au());
            if (player && prioritizeEnemies.isToggled()) {
                if (PlayerUtils.isEnemy((EntityPlayer)living)) {
                    if (!enemiesOnly) {
                        enemiesOnly = true;
                        list.clear();
                    }
                } else if (enemiesOnly) continue;
            }
            if (nearest == -1.0 || nearest > d) {
                nearest = d;
                nearestEntity = living;
            }
            list.add(living);
        }
        ArrayList<EntityLivingBase> inRange = null;
        boolean sameRange = swingRange == attackRange;
        Iterator it = list.iterator();
        while (it.hasNext()) {
            EntityLivingBase e = (EntityLivingBase)it.next();
            if (inRange == null) {
                if (!PlayerUtils.rayHits((Entity)e, swingRange)) {
                    it.remove();
                    continue;
                }
                if (!sameRange && !PlayerUtils.rayHits((Entity)e, attackRange)) continue;
                inRange = new ArrayList<EntityLivingBase>();
                inRange.add(e);
                continue;
            }
            if (!PlayerUtils.rayHits((Entity)e, attackRange)) continue;
            inRange.add(e);
        }
        if (inRange != null) {
            list = inRange;
        }
        if (list.isEmpty()) {
            if (fireballs && fireball != null) {
                inSwingRange = true;
                KillAuraModule.setTarget(fireball);
            } else if (nearestEntity != null && blockRange > swingRange && PlayerUtils.rayHits(nearestEntity, blockRange)) {
                inSwingRange = false;
                KillAuraModule.setTarget(nearestEntity);
            } else {
                KillAuraModule.setTarget(null);
            }
        } else {
            Comparator<EntityLivingBase> comparator = null;
            switch (sort) {
                case Distance: {
                    comparator = Comparator.comparingDouble(KillAuraModule::distanceSq);
                    break;
                }
                case Health: {
                    comparator = Comparator.comparingDouble(EntityLivingBase::func_110143_aJ);
                    break;
                }
                case Hurt_time: {
                    comparator = Comparator.comparingDouble(KillAuraModule::hurtTime);
                    break;
                }
                case Yaw: {
                    comparator = Comparator.comparingDouble(KillAuraModule::yawDifference);
                }
            }
            list.sort(comparator);
            long delay = switchDelay.getInput() < 100.0 && noAttackTicks > 0 ? 100L : (long)switchDelay.getInput();
            long now = System.currentTimeMillis();
            long cycle = (long)Math.min((double)list.size(), targets.getInput()) * delay;
            Entity chosen = null;
            for (EntityLivingBase e : list) {
                UUID uuid = e.func_110124_au();
                Long l = switchTimes.get(uuid);
                if (l == null) continue;
                if (l > 0L) {
                    if (Math.abs(now - l) < delay) {
                        chosen = e;
                        break;
                    }
                    if (cycle != delay) {
                        switchTimes.put(uuid, -l.longValue());
                        continue;
                    }
                    switchTimes.remove(uuid);
                    continue;
                }
                if (Math.abs(now - -l.longValue()) < cycle) continue;
                switchTimes.remove(uuid);
            }
            if (chosen == null) {
                for (EntityLivingBase e : list) {
                    if (switchTimes.get(e.func_110124_au()) != null) continue;
                    switchTimes.put(e.func_110124_au(), now);
                    chosen = e;
                    break;
                }
                if (chosen == null && KillAuraModule.exists(previousTarget)) {
                    chosen = KillAuraModule.previousTarget.entity;
                    chosen = (Entity)TabTeam.gateTarget(chosen);
                }
            }
            inSwingRange = true;
            KillAuraModule.setTarget(chosen);
        }
    }

    private static boolean slotFree(boolean attack) {
        return ScaffoldModule.pauseForKillAura() && BedAuraModule.allowsKillAura(attack);
    }

    private static boolean dropWindowItems(S30PacketWindowItems p) {
        Minecraft mc = KillAuraModule.mc();
        if (mc == null || mc.field_71439_g == null) {
            return false;
        }
        return target != null && Hypixel.skywars(2) && !Overlay.screenOpen() && p.func_148910_d().length == 45 && PlayerUtils.holdingSword() && ItemUtils.sameItem(p.func_148910_d()[mc.field_71439_g.field_71071_by.field_70461_c + 36], mc.field_71439_g.func_70694_bm());
    }

    @Override
    public boolean onReceivePacket(Packet packet, INetHandler handler) {
        if (packet instanceof S2FPacketSetSlot) {
            return !KillAuraModule.dropSetSlot((S2FPacketSetSlot)packet);
        }
        if (packet instanceof S30PacketWindowItems) {
            return !KillAuraModule.dropWindowItems((S30PacketWindowItems)packet);
        }
        return true;
    }

    @Override
    public void onPreUpdate() {
        Minecraft mc = KillAuraModule.mc();
        pendingAttack = false;
        pendingEntity = null;
        if (knockbackArrived) {
            knockbackArrived = false;
            unblockLeft = unblockOnKnockback.isToggled() ? (int)unblockTicks.getInput() : 0;
        } else if (unblockLeft > 0) {
            --unblockLeft;
        }
        if (lagNewFinishExit) {
            lagNewFinishExit = false;
            KillAuraModule.lagNewStop();
        } else if (lagNewActive && !KillAuraModule.lagNew()) {
            KillAuraModule.lagNewExit();
        }
        KillAuraModule.findTarget();
        if (manualBlockHit && !KillAuraModule.reallyBlocking()) {
            // The manual block has been released.  The next tick can attack
            // after C07 and the walking packet with the current aim.
            manualBlockHit = false;
            if (KillAuraModule.exists(target)) {
                attackQueued = true;
            }
        }
        KillAuraModule.updateAps();
        boolean canAttack = true;
        if (noAttackTicks > 0) {
            --noAttackTicks;
        }
        if (badSwapTicks > 0) {
            --badSwapTicks;
        }
        if (!KillAuraModule.exists(target)) {
            canAttack = false;
        } else if (disableInInventory.isToggled() && (PacketUtils.sentCloseWindow || Overlay.screenOpen())) {
            canAttack = false;
        } else if (mc.field_71439_g.func_71039_bw() && !KillAuraModule.reallyBlocking()) {
            // Eating, drinking or drawing a bow: vanilla cannot attack while
            // using an item, so do not send an attack packet in that state.
            canAttack = false;
        }
        if (target != null) {
            if (inSwingRange) {
                hudFade = null;
                hudSince = System.currentTimeMillis();
                KillAuraModule.updateRotations();
                if (smoothingActive()) {
                    lastClientYaw = mc.field_71439_g.field_70177_z;
                    lastClientPitch = mc.field_71439_g.field_70125_A;
                    returning = true;
                }
            }
            if (KillAuraModule.autoBlock.packet) {
                if (lagNewExitPending) {
                    canAttack = false;
                } else if (!KillAuraModule.blockAllowed() || !PlayerUtils.holdingSword()) {
                    if (lagNewActive) {
                        KillAuraModule.lagNewExit();
                        canAttack = false;
                    } else if (blockState != -1) {
                        KillAuraModule.releaseFlow(blockState);
                        blockState = -1;
                        fakeBlocking = false;
                        serverBlocking = false;
                        canAttack = false;
                    }
                } else {
                    if (blockState == 0) {
                        KillAuraModule.setBlocking(false, false);
                    }
                    if (KillAuraModule.lagNew()) {
                        canAttack = KillAuraModule.lagNewPre(canAttack);
                    } else {
                        switch (autoBlock) {
                            case Swap: {
                                if (KillAuraModule.slotFree(false)) {
                                    switch (blockState) {
                                        case 0: {
                                            KillAuraModule.setBlocking(true, true);
                                            ++blockState;
                                            break;
                                        }
                                        case -1: 
                                        case 1: {
                                            if (blockState == -1 || currentAps >= 10.0) {
                                                attackQueued = true;
                                            }
                                            KillAuraModule.rollLag();
                                            blockState = 0;
                                            KillAuraModule.swapAway();
                                            serverBlocking = false;
                                            if (lagging) break;
                                            fakeBlocking = false;
                                        }
                                    }
                                    break;
                                }
                                if (BedAuraModule.allowKillAura.isToggled()) {
                                    canAttack = false;
                                }
                                blockState = -1;
                                break;
                            }
                            case Dual: {
                                boolean free = KillAuraModule.slotFree(false);
                                boolean noSecond = false;
                                if (free) {
                                    int best = -1;
                                    int second = -1;
                                    double bestDamage = -1.0;
                                    double secondDamage = -1.0;
                                    for (int i = 0; i < InventoryPlayer.func_70451_h(); ++i) {
                                        ItemStack itemStack = mc.field_71439_g.field_71071_by.func_70301_a(i);
                                        if (!ItemUtils.isSword(itemStack)) continue;
                                        double damage = ItemUtils.attackDamage(itemStack);
                                        if (damage > bestDamage) {
                                            secondDamage = bestDamage;
                                            second = best;
                                            bestDamage = damage;
                                            best = i;
                                            continue;
                                        }
                                        if (!(damage > secondDamage)) continue;
                                        secondDamage = damage;
                                        second = i;
                                    }
                                    boolean bl = noSecond = second == -1;
                                    if (noSecond) {
                                        free = false;
                                        if (PacketUtils.lastUse == 1) {
                                            KillAuraModule.setBlocking(false, true);
                                            KillAuraModule.setBlocking(false, false);
                                        }
                                    } else if (attackQueued) {
                                        int slot;
                                        blockState = 1;
                                        int n = slot = (dualSwaps++ & 1) == 0 ? best : second;
                                        if (slot == PacketUtils.serverSlot) {
                                            slot = slot == best ? second : best;
                                        }
                                        PlayerUtils.sendSlot(slot);
                                    } else {
                                        blockState = 0;
                                    }
                                }
                                if (free) break;
                                if (BedAuraModule.allowKillAura.isToggled()) {
                                    canAttack = false;
                                }
                                blockState = noSecond ? -2 : -1;
                                break;
                            }
                            case Interact_A: 
                            case Interact_B: 
                            case Interact_C: 
                            case Interact_D: {
                                if (KillAuraModule.slotFree(false)) {
                                    switch (blockState) {
                                        case 0: {
                                            if (currentAps >= 10.0) {
                                                attackQueued = true;
                                            }
                                            if (!attackQueued || !canAttack || !KillAuraModule.slotFree(true) || !PacketUtils.noAttackPlaceOrDig()) break;
                                            ++blockState;
                                            if (autoBlock != AutoBlock.Interact_B && autoBlock != AutoBlock.Interact_C || PacketUtils.lastUse == -1) break;
                                            PlayerUtils.sendSlot(mc.field_71439_g.field_71071_by.field_70461_c);
                                            break;
                                        }
                                        case -1: 
                                        case 1: {
                                            KillAuraModule.rollLag();
                                            if (blockState == 1 || PacketUtils.lastUse == 1) {
                                                if (autoBlock == AutoBlock.Interact_B || autoBlock == AutoBlock.Interact_C) {
                                                    PlayerUtils.sendSlot(KillAuraModule.freeSlot());
                                                    if (autoBlock == AutoBlock.Interact_C) {
                                                        KillAuraModule.setBlocking(false, true);
                                                        if (lagging) {
                                                            fakeBlocking = true;
                                                        }
                                                    } else {
                                                        serverBlocking = false;
                                                        if (!lagging) {
                                                            fakeBlocking = false;
                                                        }
                                                    }
                                                } else if (serverBlocking || PacketUtils.lastUse == 1) {
                                                    if (autoBlock == AutoBlock.Interact_D) {
                                                        KillAuraModule.swapAway();
                                                    }
                                                    KillAuraModule.setBlocking(false, true);
                                                    if (lagging) {
                                                        fakeBlocking = true;
                                                    }
                                                }
                                            }
                                            blockState = 0;
                                            canAttack = false;
                                        }
                                    }
                                    if (blockState == 1) break;
                                    canAttack = false;
                                    break;
                                }
                                if (BedAuraModule.allowKillAura.isToggled()) {
                                    canAttack = false;
                                }
                                blockState = -1;
                                break;
                            }
                        }
                    }
                }
            }
        }
        if (!inSwingRange && returning) {
            returning = KillAuraModule.smoothReturn();
        }
        if (!KillAuraModule.slotFree(true)) {
            canAttack = false;
        }
        boolean forced = false;
        if (forcedAttacks > 0) {
            --forcedAttacks;
            if (autoBlock != AutoBlock.Dual || blockState == -1 || blockState == -2) {
                forced = true;
                attackQueued = true;
            }
        }
        if (attackQueued && PacketUtils.noAttackPlaceOrDig() && canAttack
                && !KillAuraModule.waitForAutoBlock()) {
            attackQueued = false;
            Entity entity = KillAuraModule.target.entity;
            boolean swinging = inSwingRange;
            boolean inReach = false;
            if (swinging) {
                boolean sameRange = attackRange == swingRange;
                boolean bl = inReach = sameRange && rotationSmoothing.isAtMin() || PlayerUtils.rayHits(entity, rotations[0], rotations[1], attackRange);
            }
            if (swinging) {
                boolean silent;
                boolean attack = true;
                boolean swing = true;
                boolean bl = silent = silentSwingWhileBlocking.isToggled() && PlayerUtils.isBlocking();
                if (noAttackTicks > 0) {
                    attack = false;
                } else if (!inReach) {
                    attack = false;
                }
                if (disableWhileBlocking.isToggled() && KillAuraModule.reallyBlocking()
                        && !AutoBlockModule.isBlocking()) {
                    // The AutoBlock module holds this block and releases it
                    // when the attack goes out, so it must not stop the attack.
                    swing = false;
                    attack = false;
                } else if (AntiKnockbackModule.disableAttackWhileDelay.isToggled() && AntiKnockbackModule.delayUntil.get() != 0L) {
                    swing = false;
                    attack = false;
                } else if (!forced && HitSelectModule.holdForKillAura(entity)) {
                    swing = false;
                    attack = false;
                } else if (ModuleManager.enabled("Displace") != null && DisplaceModule.killAura.isToggled()) {
                    if (DisplaceModule.queued) {
                        attack = false;
                    } else if (DisplaceModule.lastAt > 0L && Math.abs(System.currentTimeMillis() - DisplaceModule.lastAt) < 60L) {
                        DisplaceModule.rearm();
                    } else if (!forced) {
                        if (DisplaceModule.holding) {
                            swing = false;
                            attack = false;
                        } else if (DisplaceModule.overrideAttacks.isToggled() && DisplaceModule.canDisplace(entity, false, false)) {
                            swing = false;
                            attack = false;
                        }
                    }
                }
                if (attack) {
                    if (autoBlock == AutoBlock.Manual) {
                        // Release any sword block on this attack tick, so the
                        // release packet goes out before the walking packet and
                        // the attack.  AutoBlock sends its own release packet.
                        // The block is never dropped on a tick with no attack.
                        if (AutoBlockModule.isBlocking()) {
                            AutoBlockModule.releaseForAttack();
                        } else if (KillAuraModule.reallyBlocking()) {
                            KillAuraModule.releaseOwnBlock(mc);
                        }
                    } else if (!autoBlock.packet && KillAuraModule.reallyBlocking()) {
                        // Vanilla/Damage block: release now, so the attack is
                        // not sent while the player still blocks.
                        KillAuraModule.releaseOwnBlock(mc);
                    }
                    // Send every attack from postMotion, after the walking
                    // packet with this tick's aim rotation.  An attack sent in
                    // pre-update carries no rotation of its own and can be
                    // checked against the previous tick's aim.
                    pendingAttack = true;
                    pendingEntity = entity;
                    pendingSilent = silent;
                    attackedThisTick = true;
                } else if (swing) {
                    PlayerUtils.swing(silent, false);
                    ClickUtils.onAttackClick();
                    lagNewActed = true;
                } else {
                    KillAuraModule.setDelay(true);
                }
            }
            if (KillAuraModule.blockAllowed() && blockState == 1 && KillAuraModule.autoBlock.interacts) {
                boolean interact = true;
                boolean block = true;
                if (disableWhileBlocking.isToggled() && KillAuraModule.reallyBlocking()) {
                    interact = false;
                }
                if (inReach && interact) {
                    MovingObjectPosition hit = BotCheck.rayTrace(entity, attackRange + 0.3, mc.field_71439_g.field_70165_t, mc.field_71439_g.field_70163_u, mc.field_71439_g.field_70161_v, rotations[0], rotations[1]);
                    if (hit != null) {
                        Vec3 vec3 = new Vec3(hit.field_72307_f.field_72450_a - entity.field_70165_t, hit.field_72307_f.field_72448_b - entity.field_70163_u, hit.field_72307_f.field_72449_c - entity.field_70161_v);
                        PacketUtils.send(new C02PacketUseEntity(entity, vec3));
                        PacketUtils.send(new C02PacketUseEntity(entity, C02PacketUseEntity.Action.INTERACT));
                    } else {
                        block = false;
                    }
                }
                if (!ItemUtils.isSword(mc.field_71439_g.field_71071_by.func_70301_a(PacketUtils.serverSlot))) {
                    block = false;
                }
                if (block) {
                    KillAuraModule.setBlocking(true, true);
                }
            }
        }
        if (!pendingAttack) {
            KillAuraModule.lagNewAfterAttack();
        }
    }

    /** Sends the killaura attack: swing packet (C0A), then attack (C02). */
    private static void sendAttack(Entity entity, boolean silent) {
        attackedThisTick = true;
        attacking = true;
        PlayerUtils.attack(entity, silent);
        attacking = false;
        lagNewHit = true;
        lagNewActed = true;
        Irc.onKillAuraHit();
    }

    private static boolean lagNew() {
        return autoBlock == AutoBlock.Interact_A && autoBlockLag.getInput() >= 100.0;
    }

    private static int lagNewAps() {
        double aps = autoBlockAps.getInput();
        return aps < 4.0 ? 3 : (aps < 6.0 ? 5 : (aps < 8.5 ? 7 : 10));
    }

    private static boolean lagNewPre(boolean canAttack) {
        if (!KillAuraModule.slotFree(false)) {
            KillAuraModule.lagNewExit();
            if (BedAuraModule.allowKillAura.isToggled()) {
                canAttack = false;
            }
            return canAttack;
        }
        long now = System.currentTimeMillis();
        if (!lagNewActive) {
            lagNewActive = true;
            lagNewStage = serverBlocking ? 0 : 1;
            lagNewFlushedAt = now;
            blockState = 0;
        }
        lagNewNoAttack = false;
        lagNewActed = false;
        lagNewHit = false;
        lagNewAttackTick = false;
        if (lagNewStage == 0 || lagNewStage == 3 || lagNewStage == 5) {
            lagNewHolding = true;
            KillAuraModule.lagNewStep();
        } else if (lagNewStage == 1 || lagNewStage == 6) {
            lagNewStage = 2;
        }
        boolean bl = lagNewTimeout = now - lagNewFlushedAt >= 329L;
        if (lagNewStage == 10) {
            lagNewStage = 11;
        } else if (lagNewTimeout || lagNewStage == 2 || lagNewStage == 5 || lagNewStage == 6) {
            lagNewAttackTick = true;
            if (!lagNewNoAttack) {
                attackQueued = true;
                return canAttack;
            }
        }
        return false;
    }

    private static void lagNewStep() {
        if (lagNewStage == 0) {
            if (!serverBlocking) {
                lagNewStage = 3;
            } else if (PacketUtils.noAttackPlaceOrDig()) {
                KillAuraModule.setBlocking(false, true);
                fakeBlocking = true;
                lagNewStage = 3;
            }
            return;
        }
        switch (KillAuraModule.lagNewAps()) {
            case 3: {
                if (lagNewStage == 3) {
                    lagNewNoAttack = true;
                    lagNewStage = 5;
                    break;
                }
                if (lagNewStage != 5) break;
                lagNewNoAttack = true;
                lagNewStage = 1;
                break;
            }
            case 5: {
                if (lagNewStage != 3) break;
                lagNewNoAttack = true;
                lagNewStage = 1;
                break;
            }
            case 7: {
                if (lagNewStage != 3) break;
                lagNewStage = 2;
                break;
            }
            default: {
                lagNewStage = lagNewStage == 3 ? 6 : 1;
            }
        }
    }

    private static void lagNewAfterAttack() {
        if (!lagNewActive || !lagNewAttackTick) {
            return;
        }
        if (PacketUtils.sentSwing) {
            lagNewActed = true;
            if (PacketUtils.sentAttack) {
                lagNewHit = true;
            }
        }
        if (lagNewStage != 5 && lagNewStage != 6 && (lagNewActed || lagNewTimeout)) {
            lagNewStage = 7;
        }
    }

    private static void lagNewPost() {
        Minecraft mc = KillAuraModule.mc();
        if (lagNewExitPending) {
            lagNewExitPending = false;
            KillAuraModule.release(false);
            lagNewHolding = false;
            KillAuraModule.lagNewReleaseInbound();
            lagNewStage = 0;
            lagNewFinishExit = true;
            return;
        }
        if (lagNewStage == 7) {
            float[] rot;
            MovingObjectPosition hit;
            Entity entity;
            Entity entity2 = entity = target != null ? KillAuraModule.target.entity : null;
            if (lagNewHit && entity != null && (hit = BotCheck.rayTrace(entity, 8.0, mc.field_71439_g.field_70165_t, mc.field_71439_g.field_70163_u, mc.field_71439_g.field_70161_v, (rot = KillAuraModule.aim())[0], rot[1])) != null) {
                Vec3 vec3 = new Vec3(hit.field_72307_f.field_72450_a - entity.field_70165_t, hit.field_72307_f.field_72448_b - entity.field_70163_u, hit.field_72307_f.field_72449_c - entity.field_70161_v);
                interacting = true;
                PacketUtils.send(new C02PacketUseEntity(entity, vec3));
                PacketUtils.send(new C02PacketUseEntity(entity, C02PacketUseEntity.Action.INTERACT));
                interacting = false;
            }
            KillAuraModule.setBlocking(true, true);
            lagNewStage = 10;
            lagNewInboundSince = System.currentTimeMillis();
            lagNewInboundHold = true;
        } else if (lagNewStage == 11) {
            KillAuraModule.release(false);
            lagNewFlushedAt = System.currentTimeMillis();
            lagNewHolding = true;
            lagNewStage = 0;
            KillAuraModule.lagNewReleaseInbound();
        } else if (lagNewInboundHold && System.currentTimeMillis() - lagNewInboundSince >= 329L) {
            KillAuraModule.lagNewReleaseInbound();
        }
    }

    private static void lagNewExit() {
        if (!lagNewActive || lagNewExitPending) {
            return;
        }
        if (lagNewStage == 10 || lagNewStage == 11) {
            lagNewExitPending = true;
            return;
        }
        KillAuraModule.lagNewStop();
    }

    private static void lagNewStop() {
        if (!lagNewActive) {
            return;
        }
        lagNewActive = false;
        lagNewHolding = false;
        lagNewStage = 0;
        lagNewFinishExit = false;
        lagNewExitPending = false;
        KillAuraModule.release(false);
        if (serverBlocking && KillAuraModule.mc().field_71439_g != null) {
            KillAuraModule.setBlocking(false, true);
        }
        fakeBlocking = false;
        serverBlocking = false;
        blockState = -1;
        KillAuraModule.lagNewReleaseInbound();
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static boolean lagNewReceive(Packet<?> packet, INetHandler handler) {
        if (!(handler instanceof INetHandlerPlayClient) || KillAuraModule.mc().func_71356_B()) {
            return true;
        }
        List<Packet<?>> flush = null;
        List<Packet<?>> list = lagNewInbound;
        synchronized (list) {
            if (!lagNewInboundHold) {
                return true;
            }
            if (!(packet instanceof S08PacketPlayerPosLook || packet instanceof S01PacketJoinGame || packet instanceof S07PacketRespawn)) {
                if (!lagNewInbound.isEmpty() || packet instanceof S32PacketConfirmTransaction) {
                    lagNewInbound.add(packet);
                    lagNewInboundHandler = handler;
                    return false;
                }
                return true;
            }
            flush = KillAuraModule.lagNewDrainInbound();
        }
        KillAuraModule.lagNewReplay(flush, handler);
        return true;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void lagNewReleaseInbound() {
        List<Packet<?>> list;
        INetHandler handler;
        List<Packet<?>> list2 = lagNewInbound;
        synchronized (list2) {
            handler = lagNewInboundHandler;
            list = KillAuraModule.lagNewDrainInbound();
        }
        if (KillAuraModule.mc().field_71439_g != null) {
            KillAuraModule.lagNewReplay(list, handler);
        }
    }

    private static List<Packet<?>> lagNewDrainInbound() {
        lagNewInboundHold = false;
        lagNewInboundHandler = null;
        if (lagNewInbound.isEmpty()) {
            return null;
        }
        ArrayList list = new ArrayList(lagNewInbound);
        lagNewInbound.clear();
        return list;
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void lagNewReplay(List<Packet<?>> list, INetHandler handler) {
        if (list == null || handler == null) {
            return;
        }
        for (Packet<?> packet : list) {
            try {
                PacketUtils.reprocessing = packet;
                Hooks.onReceive(packet, handler);
            }
            catch (Throwable throwable) {
            }
            finally {
                PacketUtils.reprocessing = null;
            }
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void lagNewReset() {
        List<Packet<?>> list = held;
        synchronized (list) {
            held.clear();
        }
        list = lagNewInbound;
        synchronized (list) {
            KillAuraModule.lagNewDrainInbound();
        }
        lagNewActive = false;
        lagNewHolding = false;
        lagNewStage = 0;
        lagNewFinishExit = false;
        lagNewExitPending = false;
    }

    private static boolean rightDown() {
        return Mouse.isButtonDown((int)1);
    }

    private static void rollLag() {
        if ((lagAccumulator += (int)autoBlockLag.getInput()) >= 100) {
            lagAccumulator -= 100;
            lagging = true;
        } else {
            lagging = false;
        }
    }

    @Override
    public void onKnockback(S12PacketEntityVelocity packet, long now) {
        knockbackArrived = true;
        if (!attackOnDamage.isAtMin() && now - PacketUtils.lastVelocity > 250L) {
            KillAuraModule.forceAttacks((int)attackOnDamage.getInput());
        }
    }

    private static double distanceSq(EntityLivingBase e) {
        return KillAuraModule.mc().field_71439_g.func_70068_e((Entity)e);
    }

    @SubscribeEvent
    public void onMouse(MouseEvent e) {
        Minecraft mc = KillAuraModule.mc();
        if (e.button == 0) {
            if (e.buttonstate && target != null) {
                if (mc.field_71476_x != null && mc.field_71476_x.field_72308_g != null) {
                    e.setCanceled(true);
                } else if (KillAuraModule.autoBlock.packet && KillAuraModule.blockAllowed()) {
                    e.setCanceled(true);
                }
            }
        } else if (e.button == 1) {
            if (!e.buttonstate) {
                passedRightClick = false;
            }
            if (KillAuraModule.autoBlock.packet) {
                if (PlayerUtils.holdingSword()) {
                    int n;
                    if (target != null && manualBlock.isToggled() && blockState == -1 && (n = KeyUtils.heldHotbarKey()) != -1 && !ItemUtils.isSword(mc.field_71439_g.field_71071_by.func_70301_a(n))) {
                        return;
                    }
                    if (target == null && mc.field_71476_x != null) {
                        if (mc.field_71476_x.field_72308_g != null && BotCheck.isBot(mc.field_71476_x.field_72308_g)) {
                            fakeBlocking = false;
                            return;
                        }
                        BlockPos pos = mc.field_71476_x.func_178782_a();
                        if (pos != null && BlockUtils.isInteractable(BlockUtils.getBlock(pos))) {
                            fakeBlocking = false;
                            return;
                        }
                    }
                    if (autoBlock == AutoBlock.Dual) {
                        if (e.buttonstate) {
                            if (target == null) {
                                fakeBlocking = true;
                            }
                        } else {
                            fakeBlocking = false;
                        }
                    } else if (e.buttonstate) {
                        fakeBlocking = true;
                    } else if (target == null) {
                        fakeBlocking = false;
                    }
                    e.setCanceled(true);
                }
            } else if (autoBlock == AutoBlock.Manual && e.buttonstate && target != null && !weaponOnly.isToggled() && !PlayerUtils.holdingSword() && mc.field_71476_x.field_72308_g == null) {
                e.setCanceled(true);
            }
        }
    }

    public static boolean blockAllowed() {
        return (!manualBlock.isToggled() || KillAuraModule.rightDown()) && unblockLeft == 0;
    }

    @Override
    public void guiUpdate() {
        SliderSetting.order(attackRangeSetting, swingRangeSetting);
        SliderSetting.order(swingRangeSetting, blockRangeSetting);
        attackRange = attackRangeSetting.getInput();
        swingRange = swingRangeSetting.getInput();
        blockRange = blockRangeSetting.getInput();
        double d = Math.max(Math.max(attackRange, swingRange), blockRange) + 1.2;
        scanRangeSq = d * d;
        autoBlock = AutoBlock.values()[(int)autoBlockSetting.getInput()];
        rotation = Rotation.values()[(int)rotationSetting.getInput()];
        sort = Sort.values()[(int)sortSetting.getInput()];
    }

    private static int freeSlot() {
        int i;
        int current = PlayerUtils.currentSlot();
        InventoryPlayer inventory = KillAuraModule.mc().field_71439_g.field_71071_by;
        for (i = 0; i < 9; ++i) {
            if (i == current || inventory.func_70301_a(i) != null) continue;
            return i;
        }
        for (i = 0; i < 9; ++i) {
            Item item;
            if (i == current || (item = inventory.func_70301_a(i).func_77973_b()) == FREE_SKIP[0] || item == FREE_SKIP[1] || item == FREE_SKIP[2]) continue;
            return i;
        }
        return (current + 1) % 9;
    }

    private static float[] takeRotations() {
        float[] rot = rotations;
        rotations = null;
        if (DisplaceModule.queued) {
            DisplaceModule.queued = false;
            if (!(rot == null || target == null || attackedThisTick || disableWhileBlocking.isToggled() && KillAuraModule.reallyBlocking() || !PlayerUtils.rayHits(KillAuraModule.target.entity, rot[0], rot[1], attackRange))) {
                rot[0] = rot[0] + DisplaceModule.offset();
                ++forcedAttacks;
                skipSmoothing = true;
                DisplaceModule.startBlink();
            } else {
                DisplaceModule.clear();
            }
        }
        return rot;
    }

    @Override
    public void guiButtonToggled(ButtonSetting b) {
        if (b == hitThroughBlocks && hitThroughBlocks.isToggled()) {
            aimPoint = null;
            aimPoints.clear();
        }
    }

    static {
        autoBlock = AutoBlock.Manual;
        rotation = Rotation.Silent;
        sort = Sort.Distance;
        disabled = true;
        blockState = -1;
        attackTimer = new Timer();
        aimPoints = new HashMap();
        switchTimes = new HashMap();
        held = Collections.synchronizedList(new ArrayList());
        lagNewInbound = new ArrayList();
        hudSince = -1L;
        hudName = "";
        FREE_SKIP = new Item[]{Items.field_151111_aL, Items.field_151144_bL, Items.field_151126_ay};
    }

    private static class Timer {
        long last = 0L;

        private Timer() {
        }

        void reset() {
            this.last = System.currentTimeMillis();
        }

        boolean passed(long ms) {
            return System.currentTimeMillis() - this.last >= ms;
        }
    }

    public static class Target {
        public final Entity entity;
        public final boolean living;

        Target(Entity entity) {
            this.entity = entity;
            this.living = entity instanceof EntityLivingBase;
        }

        public float maxHealth() {
            return this.living ? ((EntityLivingBase)this.entity).func_110138_aP() : 20.0f;
        }

        public float health() {
            return this.living ? Strings.health((EntityLivingBase)this.entity) : 20.0f;
        }

        public boolean exists() {
            return this.entity != null && Minecraft.func_71410_x().field_71441_e.func_73045_a(this.entity.func_145782_y()) != null;
        }
    }

    public static enum Sort {
        Distance,
        Health,
        Hurt_time,
        Yaw;

    }

    public static enum Rotation {
        Silent,
        Lock_view,
        None;

    }

    public static enum AutoBlock {
        Manual(false, false, false),
        Vanilla(false, false, false),
        Damage(false, false, false),
        Fake(false, false, false),
        Interact_A(true, true, true),
        Interact_B(true, true, true),
        Interact_C(true, true, true),
        Interact_D(true, true, true),
        Swap(false, true, true),
        Dual(true, true, false),
        Legit(false, false, false),
        Guard(false, false, false);

        public final boolean interacts;
        public final boolean packet;
        public final boolean lags;

        private AutoBlock(boolean interacts, boolean packet, boolean lags) {
            this.interacts = interacts;
            this.packet = packet;
            this.lags = lags;
        }
    }
}
