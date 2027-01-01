package xyz.nyxware.module.network;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.INetHandler;
import net.minecraft.network.Packet;
import net.minecraft.network.play.INetHandlerPlayClient;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.network.play.server.S13PacketDestroyEntities;
import net.minecraft.network.play.server.S14PacketEntity;
import net.minecraft.network.play.server.S18PacketEntityTeleport;
import net.minecraft.network.play.server.S40PacketDisconnect;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xyz.nyxware.client.Chat;
import xyz.nyxware.client.Legit;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.PacketUtils;
import xyz.nyxware.util.Render3D;
import xyz.nyxware.util.Theme;

/**
 * Backtrack, ported from the legacy backtrack module.
 *
 * Tracks the target's server position from its movement packets.  A movement
 * packet is held when the new position is farther along the aim ray than the
 * previous one (so the old position stays hittable), and is replayed after a
 * random latency between 0 and Latency milliseconds.  Held packets are flushed
 * on teleports, disconnects, own knockback and when the module turns off.
 */
public class BacktrackModule extends Module {
    private static final Object LOCK = new Object();
    private static final Map<Packet<?>, Long> queued = new LinkedHashMap<Packet<?>, Long>();
    private static final Random random = new Random();

    public static BacktrackModule instance;
    public static SliderSetting latency;
    public static ButtonSetting showServerPosition;
    public static ButtonSetting legit;

    public static volatile boolean holding;
    public static volatile EntityLivingBase target;
    public static volatile EntityLivingBase ghost;

    private static volatile double serverX;
    private static volatile double serverY;
    private static volatile double serverZ;
    private static volatile boolean replaying;
    private static volatile Packet<?> processing;

    public BacktrackModule(int key) {
        super("Backtrack", Category.network, key);
        instance = this;
    }

    @Override
    public void link() {
        latency = (SliderSetting) ModuleManager.setting(this, "Latency");
        showServerPosition = (ButtonSetting) ModuleManager.setting(this, "Render server pos");
        legit = (ButtonSetting) ModuleManager.setting(this, "Legit");
    }

    private static boolean legitOn() {
        return legit != null && legit.isToggled();
    }

    @Override
    public void onEnable() {
        reset();
    }

    @Override
    public void onDisable() {
        flush();
    }

    @Override
    public Entity getTarget() {
        return target;
    }

    @Override
    public String getInfo() {
        return latency == null ? "" : latency.getDisplay(false);
    }

    @Override
    public void guiButtonToggled(ButtonSetting setting) {
        if (setting == showServerPosition && !setting.isToggled()) {
            ghost = null;
        }
    }

    private static void reset() {
        synchronized (LOCK) {
            queued.clear();
        }
        holding = false;
        replaying = false;
        processing = null;
        ghost = null;
        target = null;
    }

    private static Minecraft mc() {
        return Minecraft.func_71410_x();
    }

    /** Replays every held packet right now. */
    public static void flush() {
        List<Packet<?>> due = new ArrayList<Packet<?>>();
        synchronized (LOCK) {
            due.addAll(queued.keySet());
            queued.clear();
        }
        holding = false;
        ghost = null;
        replay(due);
    }

    private static void replay(List<Packet<?>> packets) {
        if (packets.isEmpty()) {
            return;
        }
        replaying = true;
        try {
            for (Packet<?> packet : packets) {
                try {
                    processing = packet;
                    PacketUtils.receive(packet);
                } catch (Throwable ignored) {
                    // Never let a replay error stop the game loop.
                } finally {
                    processing = null;
                }
            }
        } finally {
            replaying = false;
        }
    }

    private static void releaseDue() {
        List<Packet<?>> due = null;
        boolean empty;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            Iterator<Map.Entry<Packet<?>, Long>> iterator = queued.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<Packet<?>, Long> entry = iterator.next();
                if (now < entry.getValue()) {
                    break;
                }
                if (due == null) {
                    due = new ArrayList<Packet<?>>();
                }
                due.add(entry.getKey());
                iterator.remove();
            }
            empty = queued.isEmpty();
        }
        if (empty) {
            holding = false;
            ghost = null;
        }
        if (due != null) {
            replay(due);
        }
    }

    private static void queue(Packet<?> packet) {
        long max = latency == null ? 0L : (long) latency.getInput();
        if (max > 0L && legitOn()) {
            // Legit: short delay only, close to a normal ping change.
            max = Math.min(120L, Math.max(1L, Math.round((double) max * 0.75)));
            // Sometimes do not delay at all, like a normal hit.
            if (random.nextDouble() < 0.25) {
                max = 0L;
            }
        }
        long wait = max <= 0L ? 0L : (long) random.nextInt((int) max + 1);
        long releaseAt = System.currentTimeMillis() + wait;
        synchronized (LOCK) {
            for (Long last : queued.values()) {
                if (releaseAt <= last.longValue()) {
                    releaseAt = last.longValue() + 1L;
                }
            }
            queued.put(packet, releaseAt);
        }
        holding = true;
        Minecraft client = mc();
        // Entity creation must run on the client thread. onUpdate creates the
        // ghost later if this call comes from the network thread.
        if (client != null && client.func_152345_ab()
                && showServerPosition != null && showServerPosition.isToggled()
                && ghost == null && target != null) {
            makeGhost();
        }
    }

    private static void makeGhost() {
        Minecraft mc = mc();
        if (mc == null || mc.field_71441_e == null || mc.field_71439_g == null || target == null) {
            return;
        }
        EntityOtherPlayerMP copy = new EntityOtherPlayerMP((World) mc.field_71441_e,
                mc.field_71439_g.func_146103_bH());
        copy.func_82149_j((Entity) target);
        copy.func_70107_b(serverX, serverY, serverZ);
        ghost = copy;
    }

    private static void moveGhost() {
        EntityLivingBase g = ghost;
        if (g == null) {
            return;
        }
        g.field_70142_S = g.field_70165_t;
        g.field_70137_T = g.field_70163_u;
        g.field_70136_U = g.field_70161_v;
        g.func_70107_b(serverX, serverY, serverZ);
    }

    private static boolean targetValid(Minecraft mc, EntityLivingBase e) {
        return e != null && e != mc.field_71439_g && e.field_70725_aQ == 0 && e.field_70128_L == false;
    }

    private static EntityLivingBase findTarget(Minecraft mc) {
        EntityLivingBase best = null;
        double bestDist = 36.0;
        for (EntityPlayer player : mc.field_71441_e.field_73010_i) {
            if (!targetValid(mc, player)) {
                continue;
            }
            double dx = player.field_70165_t - mc.field_71439_g.field_70165_t;
            double dy = player.field_70163_u - mc.field_71439_g.field_70163_u;
            double dz = player.field_70161_v - mc.field_71439_g.field_70161_v;
            double dist = dx * dx + dy * dy + dz * dz;
            if (dist < bestDist) {
                bestDist = dist;
                best = player;
            }
        }
        return best;
    }

    /** Called once per player tick from TickDriver; Module.onUpdate has no caller in Hooks. */
    public static void tickDriver() {
        BacktrackModule module = instance;
        if (module != null && module.isEnabled()) {
            module.onUpdate();
        }
    }

    @Override
    public void onUpdate() {
        Minecraft mc = mc();
        if (mc == null || mc.field_71439_g == null || mc.field_71441_e == null || !Chat.inWorld()) {
            if (holding) {
                flush();
            }
            return;
        }
        releaseDue();
        EntityLivingBase found = findTarget(mc);
        if (found == null) {
            if (holding) {
                flush();
            }
            target = null;
            return;
        }
        if (found != target) {
            if (holding) {
                flush();
            }
            target = found;
            serverX = found.field_70165_t;
            serverY = found.field_70163_u;
            serverZ = found.field_70161_v;
        }
        if (holding && ghost == null && target != null
                && showServerPosition != null && showServerPosition.isToggled()) {
            makeGhost();
        }
        if (holding && target != null && !targetValid(mc, target)) {
            flush();
        }
    }

    @Override
    public boolean onReceivePacket(Packet packet, INetHandler handler) {
        if (replaying || packet == processing || packet == PacketUtils.reprocessing) {
            return true;
        }
        Minecraft mc = mc();
        if (!(handler instanceof INetHandlerPlayClient) || mc == null
                || mc.field_71439_g == null || mc.field_71441_e == null) {
            if (holding) {
                flush();
            }
            return true;
        }
        releaseDue();
        if (packet instanceof S08PacketPlayerPosLook || packet instanceof S40PacketDisconnect) {
            if (holding) {
                flush();
            }
            return true;
        }
        if (packet instanceof S12PacketEntityVelocity
                && ((S12PacketEntityVelocity) packet).func_149412_c() == mc.field_71439_g.func_145782_y()) {
            if (holding) {
                flush();
            }
            return true;
        }
        EntityLivingBase current = target;
        if (current == null) {
            return true;
        }
        if (packet instanceof S13PacketDestroyEntities) {
            for (int id : ((S13PacketDestroyEntities) packet).func_149098_c()) {
                if (id == current.func_145782_y()) {
                    flush();
                    break;
                }
            }
            return true;
        }
        try {
            if (packet instanceof S14PacketEntity.S15PacketEntityRelMove
                    || packet instanceof S14PacketEntity.S17PacketEntityLookMove) {
                S14PacketEntity move = (S14PacketEntity) packet;
                Entity entity = move.func_149065_a((World) mc.field_71441_e);
                if (entity == null || entity.func_145782_y() != current.func_145782_y()) {
                    return true;
                }
                double nx = serverX + (double) move.func_149062_c() / 32.0;
                double ny = serverY + (double) move.func_149061_d() / 32.0;
                double nz = serverZ + (double) move.func_149064_e() / 32.0;
                return handleMove(current, packet, nx, ny, nz);
            }
            if (packet instanceof S18PacketEntityTeleport) {
                S18PacketEntityTeleport teleport = (S18PacketEntityTeleport) packet;
                if (teleport.func_149451_c() != current.func_145782_y()) {
                    return true;
                }
                double nx = (double) teleport.func_149449_d() / 32.0;
                double ny = (double) teleport.func_149448_e() / 32.0;
                double nz = (double) teleport.func_149446_f() / 32.0;
                return handleMove(current, packet, nx, ny, nz);
            }
        } catch (Throwable ignored) {
            return true;
        }
        return true;
    }

    private static boolean handleMove(EntityLivingBase current, Packet<?> packet,
                                      double nx, double ny, double nz) {
        double oldDist = rayDistance(current, serverX, serverY, serverZ);
        double newDist = rayDistance(current, nx, ny, nz);
        boolean delay = newDist > oldDist + 0.001;
        if (delay && legitOn() && random.nextDouble() < 0.20) {
            delay = false;
        }
        if (delay) {
            serverX = nx;
            serverY = ny;
            serverZ = nz;
            queue(packet);
            moveGhost();
            return false;
        }
        serverX = nx;
        serverY = ny;
        serverZ = nz;
        moveGhost();
        return true;
    }

    /** Distance along the aim ray to the target box placed at (x, y, z). */
    private static double rayDistance(EntityLivingBase e, double x, double y, double z) {
        Minecraft mc = mc();
        if (mc == null || mc.field_71439_g == null || e == null) {
            return Double.POSITIVE_INFINITY;
        }
        EntityPlayerSP player = mc.field_71439_g;
        AxisAlignedBB bb = e.func_174813_aQ();
        double half = (bb.field_72336_d - bb.field_72340_a) * 0.5;
        double halfDepth = (bb.field_72334_f - bb.field_72339_c) * 0.5;
        double height = bb.field_72337_e - bb.field_72338_b;
        double minX = x - half;
        double minY = y;
        double minZ = z - halfDepth;
        double maxX = x + half;
        double maxY = y + height;
        double maxZ = z + halfDepth;

        double ex = player.field_70165_t;
        double ey = player.field_70163_u + (double) player.func_70047_e();
        double ez = player.field_70161_v;
        double yaw = Math.toRadians((double) player.field_70177_z);
        double pitch = Math.toRadians((double) player.field_70125_A);
        double dx = -Math.sin(yaw) * Math.cos(pitch);
        double dy = -Math.sin(pitch);
        double dz = Math.cos(yaw) * Math.cos(pitch);

        double tMin = 0.0;
        double tMax = 1.0E7;
        double[] result = new double[2];
        if (!clipAxis(ex, dx, minX, maxX, result)) {
            return Double.POSITIVE_INFINITY;
        }
        tMin = Math.max(tMin, result[0]);
        tMax = Math.min(tMax, result[1]);
        if (!clipAxis(ey, dy, minY, maxY, result)) {
            return Double.POSITIVE_INFINITY;
        }
        tMin = Math.max(tMin, result[0]);
        tMax = Math.min(tMax, result[1]);
        if (!clipAxis(ez, dz, minZ, maxZ, result)) {
            return Double.POSITIVE_INFINITY;
        }
        tMin = Math.max(tMin, result[0]);
        tMax = Math.min(tMax, result[1]);
        if (tMax < tMin) {
            return Double.POSITIVE_INFINITY;
        }
        return tMin;
    }

    private static boolean clipAxis(double origin, double dir, double min, double max, double[] out) {
        if (Math.abs(dir) < 1.0E-8) {
            if (origin < min || origin > max) {
                return false;
            }
            out[0] = -1.0E7;
            out[1] = 1.0E7;
            return true;
        }
        double t1 = (min - origin) / dir;
        double t2 = (max - origin) / dir;
        out[0] = Math.min(t1, t2);
        out[1] = Math.max(t1, t2);
        return true;
    }

    @SubscribeEvent
    public void onRenderWorld(RenderWorldLastEvent event) {
        if (!Chat.inWorld() || showServerPosition == null || !showServerPosition.isToggled()) {
            return;
        }
        EntityLivingBase g = ghost;
        if (g == null) {
            return;
        }
        Render3D.entityBox((Entity) g, 2, Theme.defaultTheme.getRGB(0.0), event.partialTicks);
    }
}
