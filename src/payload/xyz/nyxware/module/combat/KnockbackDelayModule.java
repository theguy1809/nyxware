package xyz.nyxware.module.combat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.INetHandler;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import xyz.nyxware.client.Legit;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.PacketUtils;

/**
 * Knockback Delay, ported from the legacy combat module of the same name.
 *
 * Holds incoming packets for a short time when the server sends a velocity
 * packet that hits the local player.  The delay is rolled per hit (Chance),
 * uses the shorter Air delay while the player has been on the ground for
 * fewer than 3 ticks and the longer Ground delay after that.  All packets
 * that arrive during the hold are queued and replayed in order when the
 * timer runs out.
 */
public class KnockbackDelayModule extends Module {
    private static final Object LOCK = new Object();
    private static final List<Packet<?>> held = new ArrayList<Packet<?>>();
    private static final Random random = new Random();

    public static KnockbackDelayModule instance;
    public static SliderSetting chance;
    public static SliderSetting airDelay;
    public static SliderSetting groundDelay;
    public static ButtonSetting waterCheck;

    private static volatile long releaseTime;
    private static volatile long lastHitTime;
    private static volatile int groundTicks;
    private static volatile EntityPlayer target;
    private static volatile boolean replaying;

    public KnockbackDelayModule(int key) {
        super("Knockback Delay", Category.combat, key);
        instance = this;
    }

    @Override
    public void link() {
        chance = (SliderSetting) ModuleManager.setting(this, "Chance");
        airDelay = (SliderSetting) ModuleManager.setting(this, "Air delay");
        groundDelay = (SliderSetting) ModuleManager.setting(this, "Ground delay");
        waterCheck = (ButtonSetting) ModuleManager.setting(this, "Water check");
    }

    @Override
    public String getInfo() {
        synchronized (LOCK) {
            if (!held.isEmpty()) {
                return "\u00a7cHolding";
            }
        }
        return groundDelay == null ? "" : (int) groundDelay.getInput() + "ms";
    }

    @Override
    public void onEnable() {
        synchronized (LOCK) {
            held.clear();
        }
        releaseTime = 0L;
        lastHitTime = 0L;
        groundTicks = 0;
        target = null;
        replaying = false;
    }

    @Override
    public void onDisable() {
        List<Packet<?>> due;
        synchronized (LOCK) {
            due = new ArrayList<Packet<?>>(held);
            held.clear();
        }
        // Replay the held packets so none are lost when the module turns off.
        replaying = true;
        try {
            for (Packet<?> packet : due) {
                try {
                    PacketUtils.receive(packet);
                } catch (Throwable ignored) {
                    // A broken replay must never stop the game loop.
                }
            }
        } finally {
            replaying = false;
        }
    }

    @Override
    public void onUpdate() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null || mc.field_71441_e == null) {
            return;
        }
        groundTicks = mc.field_71439_g.field_70122_E ? groundTicks + 1 : 0;
        target = findTarget(mc);
        flushHeld();
    }

    private static void flushHeld() {
        List<Packet<?>> due = null;
        synchronized (LOCK) {
            if (!held.isEmpty() && System.currentTimeMillis() >= releaseTime) {
                due = new ArrayList<Packet<?>>(held);
                held.clear();
            }
        }
        if (due == null) {
            return;
        }
        replaying = true;
        try {
            for (Packet<?> packet : due) {
                try {
                    PacketUtils.receive(packet);
                } catch (Throwable ignored) {
                    // A broken replay must never stop the game loop.
                }
            }
        } finally {
            replaying = false;
        }
    }

    /**
     * Called at the head of Hooks.onReceive.  Returns true to cancel the
     * packet (it is stored in the hold queue and replayed later).
     */
    public static boolean hookReceive(Packet<?> packet, INetHandler handler) {
        if (replaying) {
            return false;
        }
        KnockbackDelayModule module = instance;
        if (module == null || !module.enabled) {
            return false;
        }
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null || mc.field_71441_e == null) {
            return false;
        }
        synchronized (LOCK) {
            if (!held.isEmpty()) {
                held.add(packet);
                return true;
            }
        }
        if (!(packet instanceof S12PacketEntityVelocity)) {
            return false;
        }
        S12PacketEntityVelocity velocity = (S12PacketEntityVelocity) packet;
        if (velocity.func_149412_c() != mc.field_71439_g.func_145782_y()) {
            return false;
        }
        if (System.currentTimeMillis() - lastHitTime <= 475L) {
            return false;
        }
        if (!shouldDelay(mc.field_71439_g)) {
            return false;
        }
        long delay = groundTicks < 3 ? (long) airDelay.getInput()
                : (long) groundDelay.getInput();
        if (delay > 0L && Legit.on(instance)) {
            // Legit: let some knockback through, keep the rest short and
            // uneven so it looks like normal latency.
            if (random.nextDouble() < 0.20) {
                delay = 0L;
            } else {
                delay = Math.round(delay * Legit.spread(0.25));
                delay = Math.min(Math.max(1L, delay), 75L);
            }
        }
        if (delay <= 0L) {
            return false;
        }
        lastHitTime = System.currentTimeMillis();
        releaseTime = lastHitTime + delay;
        synchronized (LOCK) {
            held.add(packet);
        }
        return true;
    }

    private static boolean shouldDelay(EntityPlayerSP player) {
        if (waterCheck != null && waterCheck.isToggled() && player.func_70090_H()) {
            return false;
        }
        double c = chance == null ? 100.0 : chance.getInput();
        return random.nextInt(100) >= 100.0 - c;
    }

    private static EntityPlayer findTarget(Minecraft mc) {
        EntityPlayerSP self = mc.field_71439_g;
        EntityPlayer best = null;
        double bestDist = 25.0;
        for (EntityPlayer player : mc.field_71441_e.field_73010_i) {
            if (player == self || player.field_70725_aQ != 0) {
                continue;
            }
            double dx = player.field_70165_t - self.field_70165_t;
            double dy = player.field_70163_u - self.field_70163_u;
            double dz = player.field_70161_v - self.field_70161_v;
            double dist = dx * dx + dy * dy + dz * dz;
            if (dist > bestDist) {
                continue;
            }
            double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
            if (Math.abs(wrap(yaw - self.field_70177_z)) > 45.0) {
                continue;
            }
            bestDist = dist;
            best = player;
        }
        return best;
    }

    private static double wrap(double yaw) {
        yaw %= 360.0;
        if (yaw >= 180.0) {
            yaw -= 360.0;
        }
        if (yaw < -180.0) {
            yaw += 360.0;
        }
        return yaw;
    }
}
