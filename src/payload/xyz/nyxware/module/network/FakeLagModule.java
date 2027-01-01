package xyz.nyxware.module.network;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.network.INetHandler;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C01PacketChatMessage;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.client.C07PacketPlayerDigging;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C0EPacketClickWindow;
import net.minecraft.network.play.client.C14PacketTabComplete;
import net.minecraft.network.play.server.S0BPacketAnimation;
import net.minecraft.network.play.server.S19PacketEntityStatus;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xyz.nyxware.client.Chat;
import xyz.nyxware.client.Legit;
import xyz.nyxware.hook.Hooks;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.SettingsModule;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.ItemUtils;
import xyz.nyxware.util.PacketQueue;
import xyz.nyxware.util.PacketUtils;
import xyz.nyxware.util.Render3D;
import xyz.nyxware.util.Theme;

/**
 * Fake Lag, ported from the legacy fake lag module.
 *
 * Mode "Latency": every outgoing packet is held and dispatched when its delay
 * has expired.  Pending packets are released in order on each new outgoing
 * packet and every client tick.  Turning the module off, being cancelled by
 * another module, or attacking (optional) flushes the queue at once.
 *
 * Mode "Dynamic" and mode "Repel": ports of the legacy Fake Lag sub modules
 * (FakeLagPacketDelaySubModule and LegacyFakeLagCombatPacketQueueMode).
 */
public class FakeLagModule extends Module {
    public static final int MODE_LATENCY = 0;
    public static final int MODE_DYNAMIC = 1;
    public static final int MODE_REPEL = 2;

    public static FakeLagModule instance;
    public static SliderSetting outboundDelay;
    public static ButtonSetting disableOnAttack;
    public static ButtonSetting showServerPosition;
    public static SliderSetting mode;
    public static SliderSetting transmissionOffset;

    private static final Object lock = new Object();
    private static final ArrayDeque<Delayed> queue = new ArrayDeque<Delayed>();
    private static volatile long delay;
    private static EntityOtherPlayerMP ghost;
    private static final AtomicReference<Vec3> serverPos = new AtomicReference<Vec3>();

    private static volatile int activeMode = MODE_LATENCY;

    // ---- Dynamic mode (FakeLagPacketDelaySubModule) ----
    private static final Object dynamicLock = new Object();
    private static final List<DynamicEntry> dynamicQueue = new ArrayList<DynamicEntry>();
    private static EntityLivingBase dynamicTargetEntity;
    private static double[] dynamicLastPosition;
    private static long dynamicLastAttackTime;
    private static long dynamicLastBlockPlaceTime;
    private static long dynamicBlockPlaceCooldownUntil;

    // ---- Repel mode (LegacyFakeLagCombatPacketQueueMode) ----
    private static final Object repelLock = new Object();
    private static final List<Packet<?>> repelQueue = new ArrayList<Packet<?>>();
    private static long repelFlushDeadline;
    private static EntityLivingBase repelTarget;
    private static boolean repelFlushing;

    // ---- Attack packet timing tracker (AttackPacketTimingTracker) ----
    private static final Object trackerLock = new Object();
    private static final List<Long> hitDelays = new ArrayList<Long>();
    private static int trackerTargetId = -1;
    private static long trackerLastHitTime;
    private static long trackerLastAttackTime;

    public FakeLagModule(int key) {
        super("Fake Lag", Category.network, key);
        instance = this;
    }

    @Override
    public void link() {
        outboundDelay = (SliderSetting) ModuleManager.setting(this, "Delay");
        disableOnAttack = (ButtonSetting) ModuleManager.setting(this, "Disable on attack");
        showServerPosition = (ButtonSetting) ModuleManager.setting(this, "Show server position");
        mode = (SliderSetting) ModuleManager.setting(this, "Mode");
        transmissionOffset = (SliderSetting) ModuleManager.setting(this, "Transmission offset");
    }

    @Override
    public String getInfo() {
        return delay + "ms";
    }

    private static int mode() {
        return mode == null ? MODE_LATENCY : (int) mode.getInput();
    }

    private static long transmissionOffset() {
        return transmissionOffset == null ? 5L : (long) transmissionOffset.getInput();
    }

    private static long computeDelay() {
        long base = (long) outboundDelay.getInput();
        if (base > 0L && Legit.on(instance)) {
            base = Math.max(1L, Math.round(base * Legit.spread(0.15)));
            // Legit: an occasional short lag spike, like a real net hiccup.
            if (Math.random() < 0.05) {
                base += 20L + (long) (Math.random() * 50.0);
            }
        }
        return base;
    }

    @Override
    public void onEnable() {
        delay = computeDelay();
        activeMode = mode();
        dynamicLastAttackTime = 0L;
        dynamicLastBlockPlaceTime = 0L;
        dynamicBlockPlaceCooldownUntil = 0L;
        dynamicLastPosition = null;
        dynamicTargetEntity = null;
        repelTarget = null;
        repelFlushDeadline = 0L;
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
        dynamicFlushAll();
        repelFlush();
    }

    @Override
    public void onUpdate() {
        Minecraft mc = Minecraft.func_71410_x();
        if (!Chat.inWorld() || mc.field_71439_g == null || mc.field_71441_e == null) {
            clearAllQueues();
            return;
        }
        if (outboundDelay != null) {
            delay = computeDelay();
        }
        int currentMode = mode();
        if (currentMode != activeMode) {
            flushAllQueues();
            activeMode = currentMode;
            dynamicLastPosition = null;
            dynamicTargetEntity = null;
            repelTarget = null;
            repelFlushDeadline = 0L;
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
        if (mode() == MODE_LATENCY) {
            release(false);
        } else if (mode() == MODE_DYNAMIC) {
            dynamicTick(mc);
        } else {
            repelTick(mc);
        }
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
            clearAllQueues();
            return true;
        }
        if (!Hooks.finalSendCheck(packet)) {
            flushAllQueues();
            return false;
        }
        if (packet instanceof C02PacketUseEntity
                && ((C02PacketUseEntity) packet).func_149565_c() == C02PacketUseEntity.Action.ATTACK) {
            trackerOnAttack((C02PacketUseEntity) packet, mc);
        }
        int currentMode = mode();
        if (currentMode == MODE_DYNAMIC) {
            dynamicFlushExpired();
            boolean result = dynamicOnSend(packet, mc);
            if (packet instanceof C03PacketPlayer && ((C03PacketPlayer) packet).func_149466_j()) {
                C03PacketPlayer move = (C03PacketPlayer) packet;
                dynamicLastPosition = new double[] {move.func_149464_c(), move.func_149467_d(), move.func_149472_e()};
            }
            return result;
        }
        if (currentMode == MODE_REPEL) {
            return repelOnSend(packet, mc);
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

    @Override
    public boolean onReceivePacket(Packet packet, INetHandler handler) {
        try {
            Minecraft mc = Minecraft.func_71410_x();
            World world = (World) mc.field_71441_e;
            if (world != null) {
                if (packet instanceof S19PacketEntityStatus) {
                    S19PacketEntityStatus status = (S19PacketEntityStatus) packet;
                    if (status.func_149160_c() == 2) {
                        Entity entity = status.func_149161_a(world);
                        if (entity != null && entity.func_145782_y() == trackerTargetId) {
                            recordHitDelay();
                        }
                    }
                } else if (packet instanceof S0BPacketAnimation) {
                    S0BPacketAnimation animation = (S0BPacketAnimation) packet;
                    if (animation.func_148977_d() == 1 && animation.func_148978_c() == trackerTargetId) {
                        recordHitDelay();
                    }
                }
            }
        } catch (Throwable ignored) {
            // Never let hit tracking stop the game loop.
        }
        return true;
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

    // ------------------------------------------------------------------
    // Queue helpers shared by the modes
    // ------------------------------------------------------------------

    private static void clearAllQueues() {
        synchronized (lock) {
            queue.clear();
        }
        synchronized (dynamicLock) {
            dynamicQueue.clear();
        }
        synchronized (repelLock) {
            repelQueue.clear();
            repelFlushing = false;
        }
        dynamicTargetEntity = null;
        dynamicLastPosition = null;
        repelTarget = null;
    }

    private static void flushAllQueues() {
        if (!Chat.inWorld()) {
            clearAllQueues();
            return;
        }
        release(true);
        dynamicFlushAll();
        repelFlush();
    }

    // ------------------------------------------------------------------
    // Attack packet timing tracker (AttackPacketTimingTracker)
    // ------------------------------------------------------------------

    private static long averageHitDelay() {
        long total = 0L;
        synchronized (trackerLock) {
            if (!hitDelays.isEmpty()) {
                for (Long value : hitDelays) {
                    total += value.longValue();
                }
                total /= (long) hitDelays.size();
            }
        }
        return total;
    }

    private static int expectedHurtTimeTicks() {
        return (int) Math.floor((double) averageHitDelay() / 50.0);
    }

    private static void recordHitDelay() {
        long delayMs = System.currentTimeMillis() - trackerLastHitTime;
        if (delayMs >= 500L) {
            return;
        }
        synchronized (trackerLock) {
            hitDelays.add(Long.valueOf(delayMs));
            if (hitDelays.size() == 20) {
                hitDelays.remove(0);
            }
        }
    }

    private static void trackerOnAttack(C02PacketUseEntity packet, Minecraft mc) {
        if (mc.field_71441_e == null) {
            return;
        }
        Entity entity = packet.func_149564_a((World) mc.field_71441_e);
        if (!(entity instanceof EntityLivingBase)) {
            return;
        }
        EntityLivingBase target = (EntityLivingBase) entity;
        trackerTargetId = target.func_145782_y();
        long now = System.currentTimeMillis();
        if (target.field_70737_aN == 0 && now - trackerLastHitTime > 400L) {
            if (now - trackerLastAttackTime > averageHitDelay() * 2L) {
                trackerLastHitTime = now;
            }
        }
        trackerLastAttackTime = now;
    }

    // ------------------------------------------------------------------
    // Dynamic mode (port of FakeLagPacketDelaySubModule)
    // ------------------------------------------------------------------

    private static final class DynamicEntry {
        final Packet<?> packet;
        long releaseAt;
        boolean offsetApplied;

        DynamicEntry(Packet<?> packet, long releaseAt, boolean offsetApplied) {
            this.packet = packet;
            this.releaseAt = releaseAt;
            this.offsetApplied = offsetApplied;
        }
    }

    private static void dynamicTick(Minecraft mc) {
        dynamicUpdateTarget(mc);
        dynamicFlushExpired();
    }

    private static void dynamicUpdateTarget(Minecraft mc) {
        EntityLivingBase found = null;
        if (mc.field_71441_e != null && mc.field_71439_g != null) {
            EntityPlayerSP player = mc.field_71439_g;
            World world = (World) mc.field_71441_e;
            double reach = 10.0;
            Vec3 eye = player.func_174824_e(1.0F);
            Vec3 look = player.func_70040_Z();
            Vec3 end = eye.func_72441_c(look.field_72450_a * reach, look.field_72448_b * reach,
                    look.field_72449_c * reach);
            AxisAlignedBB search = player.func_174813_aQ()
                    .func_72321_a(look.field_72450_a * reach, look.field_72448_b * reach, look.field_72449_c * reach)
                    .func_72314_b(1.0, 1.0, 1.0);
            MovingObjectPosition blockHit = world.func_147447_a(eye, end, false, false, true);
            double blockDist = Double.MAX_VALUE;
            if (blockHit != null && blockHit.field_72313_a == MovingObjectPosition.MovingObjectType.BLOCK
                    && blockHit.field_72307_f != null) {
                blockDist = blockHit.field_72307_f.func_72436_e(eye);
            }
            List<?> entities = world.func_72839_b(player, search);
            double best = blockDist;
            for (Object value : entities) {
                if (!(value instanceof EntityLivingBase)) {
                    continue;
                }
                Entity entity = (Entity) value;
                if (entity == player) {
                    continue;
                }
                float border = entity.func_70111_Y();
                AxisAlignedBB box = entity.func_174813_aQ().func_72314_b(border, border, border);
                MovingObjectPosition hit = box.func_72327_a(eye, end);
                if (hit == null || hit.field_72307_f == null) {
                    continue;
                }
                double dist = hit.field_72307_f.func_72436_e(eye);
                if (dist < best) {
                    best = dist;
                    found = (EntityLivingBase) entity;
                }
            }
        }
        dynamicTargetEntity = found;
    }

    private static void dynamicFlushExpired() {
        long now = System.currentTimeMillis();
        ArrayList<DynamicEntry> out = null;
        synchronized (dynamicLock) {
            Iterator<DynamicEntry> iterator = dynamicQueue.iterator();
            while (iterator.hasNext()) {
                DynamicEntry entry = iterator.next();
                if (now < entry.releaseAt) {
                    break;
                }
                if (out == null) {
                    out = new ArrayList<DynamicEntry>();
                }
                out.add(entry);
                iterator.remove();
            }
        }
        if (out != null) {
            for (DynamicEntry entry : out) {
                send(entry.packet);
            }
        }
    }

    private static void dynamicFlushAll() {
        if (!Chat.inWorld()) {
            synchronized (dynamicLock) {
                dynamicQueue.clear();
            }
            return;
        }
        ArrayList<DynamicEntry> out = null;
        synchronized (dynamicLock) {
            if (!dynamicQueue.isEmpty()) {
                out = new ArrayList<DynamicEntry>(dynamicQueue);
                dynamicQueue.clear();
            }
        }
        if (out != null) {
            for (DynamicEntry entry : out) {
                send(entry.packet);
            }
        }
    }

    private static boolean dynamicReleasePending() {
        DynamicEntry first = null;
        synchronized (dynamicLock) {
            if (!dynamicQueue.isEmpty()) {
                first = dynamicQueue.remove(0);
            }
        }
        if (first == null) {
            return false;
        }
        send(first.packet);
        return true;
    }

    /**
     * Port of delaySend: holds the packet.  With "transmission offset" > 0
     * the queued packets are re-timed so they go out one after the other, spaced
     * by the offset in ms.  With offset 0 the queue is flushed and the packet
     * goes out at once.
     *
     * @return true when the packet must be sent now.
     */
    private static boolean dynamicDelaySend(Packet<?> packet) {
        long offset = transmissionOffset();
        if (offset <= 0L) {
            dynamicFlushAll();
            return true;
        }
        synchronized (dynamicLock) {
            long now = System.currentTimeMillis();
            long accumulated = 0L;
            for (DynamicEntry entry : dynamicQueue) {
                accumulated += offset;
                if (entry.offsetApplied) {
                    continue;
                }
                entry.releaseAt = now + accumulated;
                entry.offsetApplied = true;
            }
            dynamicQueue.add(new DynamicEntry(packet, now + accumulated + offset, false));
        }
        return false;
    }

    /**
     * Port of PlayerLocationSnapshot.rayIntersectionDistance: distance from
     * the eye at (fromX, fromY + 1.62, fromZ) along the look direction towards
     * (toX, toY, toZ) to the 0.6 x 1.8 player box at the target, expanded by 0.1.
     * Returns 0 when the ray misses.
     */
    private static double rayDistance(double fromX, double fromY, double fromZ,
                                      double toX, double toY, double toZ) {
        double dx = toX - fromX;
        double dy = toY - fromY;
        double dz = toZ - fromZ;
        double flat = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(-Math.atan(dx / dz));
        float pitch = (float) (-Math.toDegrees(Math.atan(dy / flat)));
        if (dz < 0.0 && dx < 0.0) {
            yaw = (float) (90.0 + Math.toDegrees(Math.atan(dz / dx)));
        } else if (dz < 0.0 && dx > 0.0) {
            yaw = (float) (-90.0 + Math.toDegrees(Math.atan(dz / dx)));
        }
        double yawRad = -yaw * Math.PI / 180.0 - Math.PI;
        double pitchRad = -pitch * Math.PI / 180.0;
        double dirX = Math.sin(yawRad) * -Math.cos(pitchRad);
        double dirY = Math.sin(pitchRad);
        double dirZ = Math.cos(yawRad) * -Math.cos(pitchRad);

        double ex = fromX;
        double ey = fromY + 1.62;
        double ez = fromZ;
        double minX = toX - 0.4;
        double maxX = toX + 0.4;
        double minY = toY - 0.1;
        double maxY = toY + 1.9;
        double minZ = toZ - 0.4;
        double maxZ = toZ + 0.4;

        double tMin = 0.0;
        double tMax = Double.MAX_VALUE;
        double[] range = new double[2];
        if (!rayAxis(ex, dirX, minX, maxX, range)) {
            return 0.0;
        }
        tMin = Math.max(tMin, range[0]);
        tMax = Math.min(tMax, range[1]);
        if (tMax < tMin) {
            return 0.0;
        }
        if (!rayAxis(ey, dirY, minY, maxY, range)) {
            return 0.0;
        }
        tMin = Math.max(tMin, range[0]);
        tMax = Math.min(tMax, range[1]);
        if (tMax < tMin) {
            return 0.0;
        }
        if (!rayAxis(ez, dirZ, minZ, maxZ, range)) {
            return 0.0;
        }
        tMin = Math.max(tMin, range[0]);
        tMax = Math.min(tMax, range[1]);
        if (tMax < tMin) {
            return 0.0;
        }
        return tMin;
    }

    private static boolean rayAxis(double origin, double dir, double min, double max, double[] out) {
        if (Math.abs(dir) < 1.0E-8) {
            if (origin < min || origin > max) {
                return false;
            }
            out[0] = Double.NEGATIVE_INFINITY;
            out[1] = Double.POSITIVE_INFINITY;
            return true;
        }
        double t1 = (min - origin) / dir;
        double t2 = (max - origin) / dir;
        out[0] = Math.min(t1, t2);
        out[1] = Math.max(t1, t2);
        return true;
    }

    private static boolean dynamicOnSend(Packet<?> packet, Minecraft mc) {
        return dynamicProcessPacket(packet, mc);
    }

    /** Port of FakeLagPacketDelaySubModule.processPacket. */
    private static boolean dynamicProcessPacket(Packet<?> packet, Minecraft mc) {
        EntityPlayerSP player = mc.field_71439_g;
        World world = (World) mc.field_71441_e;
        long now = System.currentTimeMillis();

        if (packet instanceof C02PacketUseEntity
                && ((C02PacketUseEntity) packet).func_149565_c() == C02PacketUseEntity.Action.ATTACK) {
            Entity attacked = ((C02PacketUseEntity) packet).func_149564_a(world);
            if (attacked instanceof EntityLivingBase) {
                EntityLivingBase living = (EntityLivingBase) attacked;
                int expected = expectedHurtTimeTicks();
                if (living.field_70737_aN <= expected) {
                    if (now - dynamicLastAttackTime > 250L) {
                        if (dynamicReleasePending()) {
                            return true;
                        }
                    } else {
                        dynamicLastAttackTime = now;
                    }
                } else if (living.field_70737_aN <= expected + 1 && dynamicReleasePending()) {
                    return true;
                }
            }
        } else {
            if (packet instanceof C0EPacketClickWindow || packet instanceof C01PacketChatMessage
                    || packet instanceof C07PacketPlayerDigging || packet instanceof C14PacketTabComplete) {
                return dynamicDelaySend(packet);
            }
            if (packet instanceof C08PacketPlayerBlockPlacement) {
                ItemStack stack = ((C08PacketPlayerBlockPlacement) packet).func_149574_g();
                if (stack != null) {
                    if (!ItemUtils.isSword(stack)) {
                        dynamicBlockPlaceCooldownUntil = now + 500L;
                        return dynamicDelaySend(packet);
                    }
                    if (now - dynamicLastBlockPlaceTime >= 500L) {
                        dynamicLastBlockPlaceTime = now;
                        return dynamicDelaySend(packet);
                    }
                }
            } else if (dynamicBlockPlaceCooldownUntil > now
                    || (player.func_71039_bw() && !player.func_70632_aY())
                    || (!player.field_70122_E && player.field_70143_R > 3.0F)) {
                return dynamicDelaySend(packet);
            }
        }

        EntityLivingBase target = dynamicTargetEntity;
        if (target != null && !target.field_70128_L && target.field_70725_aQ == 0) {
            if (packet instanceof C03PacketPlayer && ((C03PacketPlayer) packet).func_149466_j()) {
                if (dynamicLastPosition != null) {
                    C03PacketPlayer move = (C03PacketPlayer) packet;
                    double lastDist = rayDistance(dynamicLastPosition[0], dynamicLastPosition[1],
                            dynamicLastPosition[2], target.field_70165_t, target.field_70163_u, target.field_70161_v);
                    double newDist = rayDistance(move.func_149464_c(), move.func_149467_d(), move.func_149472_e(),
                            target.field_70165_t, target.field_70163_u, target.field_70161_v);
                    if (lastDist < newDist - 0.03) {
                        return dynamicDelaySend(packet);
                    }
                }
            }
        } else {
            return dynamicDelaySend(packet);
        }

        long baseDelay = delay;
        long sendTime = now + baseDelay;
        long lastPositionPacketTime = now;
        synchronized (dynamicLock) {
            for (DynamicEntry entry : dynamicQueue) {
                if (entry.packet instanceof C03PacketPlayer
                        && ((C03PacketPlayer) entry.packet).func_149466_j()) {
                    lastPositionPacketTime = entry.releaseAt;
                }
            }
            sendTime = Math.min(lastPositionPacketTime + 90L, sendTime);
            dynamicQueue.add(new DynamicEntry(packet, sendTime, false));
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Repel mode (port of LegacyFakeLagCombatPacketQueueMode)
    // ------------------------------------------------------------------

    private static void repelTick(Minecraft mc) {
        EntityLivingBase target = repelTarget;
        if (target != null
                && target.field_70737_aN > 0
                && target.field_70737_aN <= expectedHurtTimeTicks()
                && !repelQueue.isEmpty()
                && mc.func_147114_u() != null) {
            repelFlush();
        }
    }

    private static void repelFlush() {
        if (!Chat.inWorld()) {
            synchronized (repelLock) {
                repelQueue.clear();
            }
            return;
        }
        ArrayList<Packet<?>> out = null;
        synchronized (repelLock) {
            if (repelQueue.isEmpty() || repelFlushing) {
                return;
            }
            repelFlushing = true;
            out = new ArrayList<Packet<?>>(repelQueue);
            repelQueue.clear();
        }
        try {
            for (Packet<?> packet : out) {
                send(packet);
            }
        } finally {
            synchronized (repelLock) {
                repelFlushing = false;
            }
        }
    }

    /** Port of LegacyFakeLagCombatPacketQueueMode.onPacketSend. */
    private static boolean repelOnSend(Packet<?> packet, Minecraft mc) {
        synchronized (repelLock) {
            if (repelFlushing) {
                return true;
            }
            if (!repelQueue.isEmpty()) {
                boolean shouldFlush = System.currentTimeMillis() >= repelFlushDeadline;
                if (packet instanceof C02PacketUseEntity
                        && ((C02PacketUseEntity) packet).func_149565_c() == C02PacketUseEntity.Action.ATTACK) {
                    shouldFlush = true;
                }
                if (packet instanceof C01PacketChatMessage) {
                    shouldFlush = true;
                }
                repelQueue.add(packet);
                if (shouldFlush) {
                    repelFlush();
                }
                return false;
            }
        }
        if (packet instanceof C02PacketUseEntity
                && ((C02PacketUseEntity) packet).func_149565_c() == C02PacketUseEntity.Action.ATTACK) {
            Entity entity = ((C02PacketUseEntity) packet).func_149564_a((World) mc.field_71441_e);
            if (entity instanceof EntityLivingBase) {
                EntityLivingBase target = (EntityLivingBase) entity;
                repelTarget = target;
                long delayMs = delay + (long) ThreadLocalRandom.current().nextInt(100);
                if (target.field_70737_aN > 0 && target.field_70737_aN <= (int) Math.ceil((double) delayMs / 50.0)) {
                    synchronized (repelLock) {
                        repelQueue.add(packet);
                        repelFlushDeadline = System.currentTimeMillis() + delayMs;
                    }
                    return false;
                }
            }
        }
        return true;
    }

    @SubscribeEvent
    public void onRenderWorld(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.func_71410_x();
        if (Chat.inWorld() && mode() == MODE_DYNAMIC) {
            dynamicTick(mc);
        }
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
