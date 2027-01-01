/*
 * AutoBlock module, full port of Slinky's Auto Block.
 *
 * Settings and behaviour follow slinky/src/logic/combat/auto_block.cpp:
 * hold the use key to block while a target is in range, let go after the hold
 * time so you can hit, block again after a short cooldown, lag outgoing packets
 * by chance, and optionally force the block animation.
 */
package xyz.nyxware.module.combat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import org.lwjgl.input.Mouse;
import xyz.nyxware.client.Legit;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.ItemUtils;
import xyz.nyxware.util.KeyUtils;
import xyz.nyxware.util.PacketQueue;
import xyz.nyxware.util.PlayerUtils;

public class AutoBlockModule
extends Module {
    public static AutoBlockModule instance;
    public static SliderSetting range;
    public static SliderSetting maxHurtTime;
    public static SliderSetting maxHoldTime;
    public static ButtonSetting fakeAnimation;
    public static ButtonSetting animationRequireTarget;
    public static SliderSetting lagChance;
    public static SliderSetting lagDuration;
    public static ButtonSetting lagFlushAttack;
    public static ButtonSetting lagReblock;
    public static ButtonSetting requireLeft;
    public static ButtonSetting requireRight;
    public static ButtonSetting requireDamage;
    public static ButtonSetting legit;

    private static boolean blocking;
    private static boolean keyForced;
    private static boolean rightMouseRequired;
    private static boolean fakeAnimationThisTick;
    private static boolean hitTarget;
    private static volatile int lagTicksLeft;
    private static boolean lagOpen;
    private static int ticksHeld;
    private static int reblockCooldown;
    private static int tickCount;
    private static int blockStartTick = -1;
    private static int lastHurtTime;
    private static float lastHealth;
    private static boolean attackReleaseHold;
    private static boolean reblockAfterAttack;
    private static boolean sendingRelease;
    private static boolean releaseSent;
    private static int ticksSinceTargetHit;
    private static int lastTargetId;
    private static int legitBlockDelay = -1;
    private static Entity target;

    public AutoBlockModule(int key) {
        super("AutoBlock", Category.combat, key);
        instance = this;
    }

    @Override
    public void link() {
        range = (SliderSetting)ModuleManager.setting(this, "Range");
        maxHurtTime = (SliderSetting)ModuleManager.setting(this, "Maximum hurt time");
        maxHoldTime = (SliderSetting)ModuleManager.setting(this, "Maximum hold duration");
        fakeAnimation = (ButtonSetting)ModuleManager.setting(this, "Enabled");
        animationRequireTarget = (ButtonSetting)ModuleManager.setting(this, "Only within range");
        lagChance = (SliderSetting)ModuleManager.setting(this, "Chance");
        lagDuration = (SliderSetting)ModuleManager.setting(this, "Maximum duration");
        lagFlushAttack = (ButtonSetting)ModuleManager.setting(this, "Prevent delaying attacks");
        lagReblock = (ButtonSetting)ModuleManager.setting(this, "Block again immediately");
        requireLeft = (ButtonSetting)ModuleManager.setting(this, "Left mouse pressed");
        requireRight = (ButtonSetting)ModuleManager.setting(this, "Right mouse pressed");
        requireDamage = (ButtonSetting)ModuleManager.setting(this, "Damaged");
        legit = (ButtonSetting)ModuleManager.setting(this, "Legit");
        if (animationRequireTarget != null) {
            animationRequireTarget.visibility = () -> fakeAnimation != null && fakeAnimation.isToggled();
        }
        this.guiUpdate();
    }

    @Override
    public void onEnable() {
        resetState();
    }

    @Override
    public void onDisable() {
        releaseState();
    }

    @Override
    public void afterDisable() {
        releaseState();
    }

    @Override
    public boolean isFakeBlocking() {
        return fakeAnimationThisTick;
    }

    /**
     * Called once per player tick from TickDriver.  Hooks.postMotion() and
     * the module list in Hooks.preUpdate() do not include AutoBlock, and the
     * post-motion hook only runs from the player mixin, which is skipped when
     * the player class loaded before injection.  So the module drives itself.
     */
    public static void tickDriver() {
        AutoBlockModule module = AutoBlockModule.instance;
        if (module == null || !module.isEnabled()) {
            return;
        }
        ++tickCount;
        tick();
    }

    /** True when the AutoBlock module is enabled. */
    public static boolean isActive() {
        AutoBlockModule module = AutoBlockModule.instance;
        return module != null && module.isEnabled();
    }

    /** True while the module itself holds the use key to block. */
    public static boolean isBlocking() {
        return blocking;
    }

    /**
     * True when the block has been on the server for at least one full tick.
     * The block starts with the C08 sent on the tick after the key press.  A
     * release on that same tick would show the server C08 then C07 with no
     * block in between, so KillAura waits while this is false.
     */
    public static boolean blockReadyForRelease() {
        return blocking && blockStartTick >= 0 && tickCount > blockStartTick;
    }

    /** Drops the block at once: the use key goes up and stays up. */
    private static void unblock() {
        AutoBlockModule.setUseKey(false);
        keyForced = true;
        blocking = false;
        ticksHeld = 0;
        blockStartTick = -1;
    }

    /**
     * Stops the block for a KillAura attack that goes out in this tick.
     * Returns true if the module was blocking.  The use key goes up and the
     * release packet is sent now, so the attack that follows in the same tick
     * reaches the server after the release and not while blocking.  The
     * module blocks again after the attack.
     */
    public static boolean releaseForAttack() {
        if (!AutoBlockModule.isActive() || !blocking) {
            return false;
        }
        // Hold the block for at least one full tick before the release.
        if (!AutoBlockModule.blockReadyForRelease()) {
            return false;
        }
        AutoBlockModule.unblock();
        // Send the release packet now, so the server does not see the attack
        // while the player still blocks.  This is the same call vanilla uses
        // when the use key goes up.
        releaseSent = false;
        if (mc != null && mc.field_71442_b != null && mc.field_71439_g != null
                && mc.field_71439_g.func_71039_bw()) {
            sendingRelease = true;
            try {
                mc.field_71442_b.func_78766_c(mc.field_71439_g);
            } finally {
                sendingRelease = false;
            }
        }
        // Hold the release until the attack has gone out.  A new hit must not
        // clear this cooldown and re-press the key before the attack packet.
        attackReleaseHold = true;
        rightMouseRequired = false;
        legitBlockDelay = -1;
        // Keep the key up until the attack is out, so the block does not
        // start again in the same tick.
        reblockCooldown = Math.max(reblockCooldown, 2);
        return true;
    }

    @Override
    public boolean onSendPacket(Packet<?> packet) {
        // Hooks.onSend() ignores the return value of AutoBlock's packet hook,
        // so the release dedupe lives in KillAuraModule.onSendPacket(), which
        // calls allowReleasePacket() below.
        if (packet instanceof C08PacketPlayerBlockPlacement) {
            // A new block starts, so a later release belongs to it.
            releaseSent = false;
            if (blocking) {
                // Remember the tick the server got the block start.  The
                // release must wait until a later tick.
                blockStartTick = tickCount;
            }
        }
        if (packet instanceof C02PacketUseEntity && ((C02PacketUseEntity)packet).func_149565_c() == C02PacketUseEntity.Action.ATTACK) {
            if (!holdingSword()) {
                stopLag();
            }
            if (attackReleaseHold) {
                // The attack is out, so the release hold has done its job.  A
                // new hit that landed on the release tick can now start the
                // block at once.
                attackReleaseHold = false;
                if (reblockAfterAttack) {
                    reblockAfterAttack = false;
                    reblockCooldown = 0;
                }
            }
            hitTarget = true;
            if (lagTicksLeft != 0 && lagFlushAttack != null && lagFlushAttack.isToggled()) {
                stopLag();
            }
        }
        return true;
    }

    /**
     * Checks a C07 RELEASE_USE_ITEM that is about to go out.  Called from
     * KillAuraModule.onSendPacket(), because the hook return value there is
     * honored and the one from AutoBlock is ignored.  Returns false to drop a
     * second release that vanilla sends on the next tick when its use key saw
     * the forced key state go up after our own release already went out.
     */
    public static boolean allowReleasePacket() {
        if (sendingRelease) {
            // Our own release for the KillAura attack.  Let it go out and
            // remember that this attack already has its release packet.
            releaseSent = true;
            return true;
        }
        if (releaseSent) {
            // A second release with no new block in between.  Drop it, so
            // only one release packet goes out per attack.  Keep the flag
            // until a new block (C08) or a new release starts a new cycle.
            return false;
        }
        return true;
    }

    private static boolean holdingSword() {
        EntityPlayerSP player = mc.field_71439_g;
        return player != null && ItemUtils.isSword(player.func_70694_bm());
    }

    private static int useKeyCode() {
        return mc.field_71474_y.field_74313_G.func_151463_i();
    }

    private static void setUseKey(boolean pressed) {
        KeyBinding.func_74510_a((int)AutoBlockModule.useKeyCode(), (boolean)pressed);
    }

    private static void restoreUseKey() {
        // Give the use key back to the player: pressed only while the player
        // holds it.  Never force the key up against the player's own
        // right-click block.
        AutoBlockModule.setUseKey(KeyUtils.isDown(AutoBlockModule.useKeyCode()));
    }

    private static void pressUseKey() {
        KeyBinding.func_74507_a((int)AutoBlockModule.useKeyCode());
    }

    private static boolean randomChance(float chance) {
        return chance > (float)Math.random();
    }

    private static int randomRound(float value) {
        int whole = (int)value;
        return randomChance(value - (float)whole) ? whole + 1 : whole;
    }

    private static double setting(SliderSetting setting, double fallback) {
        return setting != null ? setting.getInput() : fallback;
    }

    private static boolean toggled(ButtonSetting setting, boolean fallback) {
        return setting != null ? setting.isToggled() : fallback;
    }

    private static boolean legitOn() {
        return legit != null && legit.isToggled();
    }

    private static boolean inRange() {
        if (target == null) {
            return false;
        }
        double r = AutoBlockModule.setting(range, 3.1);
        if (KillAuraModule.instance != null && KillAuraModule.instance.isEnabled()) {
            // Match KillAura's reach, so a target it can hit is also blocked.
            r = Math.max(r, KillAuraModule.attackRange + 0.7);
        }
        return mc.field_71439_g.func_70068_e(target) < r * r;
    }

    private static boolean validTarget(Entity entity) {
        // KillAura already applied its own target filters.
        if (!(entity instanceof EntityLivingBase)) {
            return false;
        }
        EntityLivingBase living = (EntityLivingBase)entity;
        return living != mc.field_71439_g && living.field_70725_aQ == 0;
    }

    private static Entity findTarget() {
        if (mc.field_71439_g == null || mc.field_71441_e == null) {
            return null;
        }
        // Only block the target KillAura attacks.  Do not pick other nearby
        // entities (teammates, mobs, NPCs), and do nothing while KillAura is
        // off, even if an entity stands next to the player.
        if (KillAuraModule.instance == null || !KillAuraModule.instance.isEnabled()
                || KillAuraModule.target == null || !KillAuraModule.hasTarget()) {
            return null;
        }
        Entity killAuraTarget = KillAuraModule.target.entity;
        return AutoBlockModule.validTarget(killAuraTarget) ? killAuraTarget : null;
    }

    private static void startLag() {
        if (lagTicksLeft > 0 && !lagOpen) {
            PacketQueue.open();
            lagOpen = true;
        }
    }

    private static void stopLag() {
        lagTicksLeft = 0;
        if (lagOpen) {
            lagOpen = false;
            PacketQueue.close();
        }
    }

    private static void releaseState() {
        if (keyForced) {
            rightMouseRequired = false;
            AutoBlockModule.setUseKey(KeyUtils.isDown(AutoBlockModule.useKeyCode()));
            keyForced = false;
        }
        resetState();
    }

    private static void resetState() {
        blocking = false;
        keyForced = false;
        rightMouseRequired = false;
        fakeAnimationThisTick = false;
        hitTarget = false;
        ticksHeld = 0;
        reblockCooldown = 0;
        lastHurtTime = 0;
        lastHealth = 0.0f;
        attackReleaseHold = false;
        reblockAfterAttack = false;
        sendingRelease = false;
        releaseSent = false;
        blockStartTick = -1;
        ticksSinceTargetHit = 0;
        lastTargetId = 0;
        legitBlockDelay = -1;
        target = null;
        AutoBlockModule.stopLag();
    }

    // Slinky auto_block_on_tick: block / unblock and the lag state machine.
    private static void tick() {
        EntityPlayerSP player = mc.field_71439_g;
        fakeAnimationThisTick = false;
        if (reblockCooldown != 0) {
            --reblockCooldown;
        }
        if (player == null || mc.field_71441_e == null || mc.field_71462_r != null) {
            // Give the use key back to the player before the state is cleared,
            // so the module is not "blocking" while the key is up.
            rightMouseRequired = false;
            if (keyForced) {
                AutoBlockModule.restoreUseKey();
                keyForced = false;
            }
            blocking = false;
            ticksHeld = 0;
            lastHurtTime = 0;
            lastHealth = 0.0f;
            attackReleaseHold = false;
            reblockAfterAttack = false;
            legitBlockDelay = -1;
            target = null;
            AutoBlockModule.stopLag();
            return;
        }
        target = AutoBlockModule.findTarget();
        if (target == null) {
            // No KillAura target means no attack is pending, so no attack
            // packet will clear the release hold.  Drop it here; otherwise a
            // later hit edge would only set reblockAfterAttack and the block
            // would stay held.  Also give the use key back to the player at
            // once, so the player's own right-click block works.
            rightMouseRequired = false;
            AutoBlockModule.restoreUseKey();
            keyForced = false;
            blocking = false;
            ticksHeld = 0;
            attackReleaseHold = false;
            reblockAfterAttack = false;
            legitBlockDelay = -1;
        }
        int hurtTime = player.field_70737_aN;
        float health = player.func_110143_aJ();
        // A health drop also marks a new hit.  With no-hit-delay bots the
        // server sends a hit every tick, so hurtTime can stay at 10 and the
        // hurtTime edge never fires.
        boolean hurtEdge = hurtTime == 10 && lastHurtTime != 10
                || lastHealth > 0.0f && health < lastHealth;
        lastHurtTime = hurtTime;
        lastHealth = health;
        boolean sword = ItemUtils.isSword(player.func_70694_bm());
        rightMouseRequired = false;
        // KillAura handles the block itself in every AutoBlock mode except
        // Manual.  Do not hold the use key at the same time: KillAura cancels
        // the release packet in the packet modes, which keeps the server
        // blocking while the client thinks the block is gone.
        boolean killAuraBlocks = KillAuraModule.instance != null
                && KillAuraModule.instance.isEnabled()
                && KillAuraModule.hasTarget()
                && KillAuraModule.autoBlock != null
                && KillAuraModule.autoBlock != KillAuraModule.AutoBlock.Manual;
        boolean ready = false;
        if (sword && !killAuraBlocks && target != null && AutoBlockModule.inRange()
                && (!AutoBlockModule.toggled(requireLeft, false)
                || Mouse.isButtonDown((int)0) || PlayerUtils.isClicking())) {
            // PlayerUtils.isClicking() is also true while KillAura is hitting,
            // so the toggle works without holding the left mouse button.
            boolean needRight = AutoBlockModule.toggled(requireRight, false);
            rightMouseRequired = needRight;
            int hurtLimit = AutoBlockModule.randomRound((float)(AutoBlockModule.setting(maxHurtTime, 300.0) / 50.0));
            ready = needRight == Mouse.isButtonDown((int)1)
                    && hurtTime <= hurtLimit
                    && !(hurtTime == 0 && AutoBlockModule.toggled(requireDamage, false));
        }
        if (ready) {
            // Hold the use key while blocking.  Press it only when the block
            // starts (below), not every tick.
            AutoBlockModule.setUseKey(blocking);
            keyForced = true;
            if (AutoBlockModule.toggled(fakeAnimation, false)
                    && (!AutoBlockModule.toggled(animationRequireTarget, false) || AutoBlockModule.inRange())) {
                fakeAnimationThisTick = true;
            }
        } else {
            AutoBlockModule.restoreUseKey();
            keyForced = false;
            attackReleaseHold = false;
            reblockAfterAttack = false;
        }
        // A new hit lets the block start again at once.  Do not clear the
        // cooldown that keeps the key up for an attack, or the release packet
        // never goes out and the block stays up while attacking.  If the hit
        // lands on the release tick, keep it and apply it when the attack
        // goes out (see onSendPacket).
        if (hurtEdge) {
            if (attackReleaseHold) {
                reblockAfterAttack = true;
            } else {
                reblockCooldown = 0;
            }
        }
        int ticks = ++ticksSinceTargetHit;
        boolean hit = false;
        if (ticks >= 10 && hitTarget) {
            hit = true;
            ticksSinceTargetHit = 0;
        }
        hitTarget = false;
        int targetId = target != null ? target.func_145782_y() : 0;
        if (targetId != lastTargetId) {
            lastTargetId = targetId;
            ticksSinceTargetHit = 0;
            hit = true;
        }
        if (lagTicksLeft != 0) {
            if (hit && AutoBlockModule.toggled(lagFlushAttack, true)) {
                AutoBlockModule.stopLag();
            } else {
                --lagTicksLeft;
                if (lagTicksLeft == 0) {
                    AutoBlockModule.stopLag();
                    if (AutoBlockModule.toggled(lagReblock, false)) {
                        reblockCooldown = 0;
                    }
                }
            }
        }
        if (blocking) {
            if (!ready) {
                // The key was already given back; do not claim we still hold it.
                blocking = false;
                ticksHeld = 0;
                return;
            }
            // Hold the block until KillAura sends an attack.  KillAura calls
            // releaseForAttack() on the attack tick, and the release packet
            // goes out before the attack.  Do not drop the block on a tick
            // where KillAura does not attack.
            ++ticksHeld;
            return;
        }
        if (!(ready && reblockCooldown == 0)) {
            legitBlockDelay = -1;
            return;
        }
        if (!AutoBlockModule.inRange()) {
            legitBlockDelay = -1;
            return;
        }
        if (AutoBlockModule.legitOn()) {
            if (legitBlockDelay < 0) {
                // Legit: human reaction time, with an occasional slow block.
                int reaction = 1 + (int)(Math.random() * 3.0);
                if (Math.random() < 0.15) {
                    reaction += 1 + (int)(Math.random() * 2.0);
                }
                legitBlockDelay = reaction;
            }
            if (legitBlockDelay > 0) {
                --legitBlockDelay;
                return;
            }
        }
        legitBlockDelay = -1;
        AutoBlockModule.setUseKey(true);
        AutoBlockModule.pressUseKey();
        keyForced = true;
        blocking = true;
        blockStartTick = -1;
        attackReleaseHold = false;
        reblockAfterAttack = false;
        // Shorter gap between blocks: more time covered, faster combos.
        reblockCooldown = 4;
        ticksHeld = 0;
        AutoBlockModule.stopLag();
    }
}
