package xyz.nyxware.module.network;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.entity.Entity;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xyz.nyxware.client.Chat;
import xyz.nyxware.hook.Hooks;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.SettingsModule;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.PacketQueue;
import xyz.nyxware.util.PacketUtils;
import xyz.nyxware.util.Render3D;
import xyz.nyxware.util.Theme;

/**
 * Fake Lag, ported from the legacy fake lag module (Latency mode).
 *
 * Every outgoing packet is held and dispatched when its delay has expired.
 * Pending packets are released in order on each new outgoing packet and every
 * client tick.  Turning the module off, being cancelled by another module, or
 * attacking (optional) flushes the queue at once.
 */
public class FakeLagModule extends Module {
    public static FakeLagModule instance;
    public static SliderSetting outboundDelay;
    public static ButtonSetting disableOnAttack;
    public static ButtonSetting showServerPosition;

    private static final Object lock = new Object();
    private static final ArrayDeque<Delayed> queue = new ArrayDeque<Delayed>();
    private static volatile long delay;
    private static EntityOtherPlayerMP ghost;
    private static final AtomicReference<Vec3> serverPos = new AtomicReference<Vec3>();

    public FakeLagModule(int key) {
        super("Fake Lag", Category.network, key);
        instance = this;
    }

    @Override
    public void link() {
        outboundDelay = (SliderSetting) ModuleManager.setting(this, "Delay");
        disableOnAttack = (ButtonSetting) ModuleManager.setting(this, "Disable on attack");
        showServerPosition = (ButtonSetting) ModuleManager.setting(this, "Show server position");
    }

    @Override
    public String getInfo() {
        return delay + "ms";
    }

    @Override
    public void onEnable() {
        delay = (long) outboundDelay.getInput();
        if (showServerPosition != null && showServerPosition.enabled && Chat.inWorld()) {
            spawnGhost();
        } else {
            ghost = null;
        }
    }

    @Override
    public void onDisable() {
        ghost = null;
        release(true);
    }

    @Override
    public void onUpdate() {
        Minecraft mc = Minecraft.func_71410_x();
        if (!Chat.inWorld() || mc.field_71439_g == null || mc.field_71441_e == null) {
            if (!queue.isEmpty()) {
                synchronized (lock) {
                    queue.clear();
                }
            }
            return;
        }
        if (outboundDelay != null && delay != (long) outboundDelay.getInput()) {
            delay = (long) outboundDelay.getInput();
        }
        if (ghost != null) {
            ghost.field_70142_S = ghost.field_70165_t;
            ghost.field_70137_T = ghost.field_70163_u;
            ghost.field_70136_U = ghost.field_70161_v;
            Vec3 pos = serverPos.get();
            if (pos != null) {
                ghost.func_70107_b(pos.field_72450_a, pos.field_72448_b, pos.field_72449_c);
            }
        }
        release(false);
    }

    @Override
    public void guiButtonToggled(ButtonSetting setting) {
        if (setting == showServerPosition) {
            if (setting.enabled && Chat.inWorld()) {
                spawnGhost();
            } else {
                ghost = null;
            }
        }
    }

    private static void spawnGhost() {
        Minecraft mc = Minecraft.func_71410_x();
        ghost = new EntityOtherPlayerMP((World) mc.field_71441_e, mc.field_71439_g.func_146103_bH());
        ghost.func_145769_d(-170);
        ghost.func_82149_j((Entity) mc.field_71439_g);
        serverPos.set(new Vec3(ghost.field_70165_t, ghost.field_70163_u, ghost.field_70161_v));
    }

    @Override
    public boolean onSendPacket(Packet<?> packet) {
        Minecraft mc = Minecraft.func_71410_x();
        if (!Chat.inWorld() || mc.field_71439_g == null || mc.field_71441_e == null) {
            release(false);
            return true;
        }
        if (!Hooks.finalSendCheck(packet)) {
            release(true);
            return false;
        }
        release(false);
        if (packet instanceof C02PacketUseEntity
                && ((C02PacketUseEntity) packet).func_149565_c() == C02PacketUseEntity.Action.ATTACK
                && disableOnAttack != null && disableOnAttack.enabled) {
            instance.disable();
            return true;
        }
        long now = System.currentTimeMillis();
        synchronized (lock) {
            queue.addLast(new Delayed(packet, now + delay));
        }
        return false;
    }

    /** Sends every queued packet whose delay expired (or all of them when forced). */
    public static void release(boolean all) {
        if (!Chat.inWorld()) {
            synchronized (lock) {
                queue.clear();
            }
            return;
        }
        ArrayList<Delayed> out = null;
        synchronized (lock) {
            if (queue.isEmpty()) {
                return;
            }
            if (all) {
                out = new ArrayList<Delayed>(queue.size());
                while (!queue.isEmpty()) {
                    out.add(queue.removeFirst());
                }
            } else {
                long now = System.currentTimeMillis();
                while (!queue.isEmpty() && queue.peekFirst().time <= now) {
                    if (out == null) {
                        out = new ArrayList<Delayed>();
                    }
                    out.add(queue.removeFirst());
                }
            }
        }
        if (out == null) {
            return;
        }
        for (Delayed d : out) {
            send(d.packet);
        }
    }

    private static void send(Packet<?> packet) {
        if (packet instanceof C03PacketPlayer) {
            C03PacketPlayer player = (C03PacketPlayer) packet;
            if (player.func_149466_j()) {
                serverPos.set(new Vec3(player.func_149464_c(), player.func_149467_d(), player.func_149472_e()));
            }
        }
        if (PacketQueue.active) {
            PacketQueue.hold(packet);
            return;
        }
        try {
            PacketUtils.sendQueued(packet);
        } catch (Throwable ignored) {
            // Drop the packet if the channel is gone.
        }
    }

    @SubscribeEvent
    public void onRenderWorld(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.func_71410_x();
        if (ghost == null || BlinkModule.ghost != null || LagRangeModule.ghost != null
                || !Chat.inWorld() || mc.func_71356_B()) {
            return;
        }
        if (SettingsModule.hideFirstPersonSelfEsp.enabled && mc.field_71474_y.field_74320_O == 0) {
            return;
        }
        Render3D.entityBox((Entity) ghost, 2, Theme.defaultTheme.getRGB(0.0), event.partialTicks);
    }

    private static final class Delayed {
        final Packet<?> packet;
        final long time;

        Delayed(Packet<?> packet, long time) {
            this.packet = packet;
            this.time = time;
        }
    }
}
