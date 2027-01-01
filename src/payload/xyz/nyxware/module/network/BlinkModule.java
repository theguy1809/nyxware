package xyz.nyxware.module.network;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.network.INetHandler;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xyz.nyxware.client.Chat;
import xyz.nyxware.client.Legit;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.SettingsModule;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.PacketQueue;
import xyz.nyxware.util.PacketUtils;
import xyz.nyxware.util.Render3D;
import xyz.nyxware.util.RenderUtils;
import xyz.nyxware.util.Theme;

/**
 * Blink, ported from the legacy blink module.
 *
 * Chokes outgoing packets until the module turns off (or the send threshold is
 * reached).  Optional extras: choke incoming packets too, leave a breadcrumb
 * trail, show a fake player at the position the server still sees, and auto
 * send after a number of held packets.  The held packets stay in PacketQueue.
 */
public class BlinkModule extends Module {
    public static BlinkModule instance;
    public static ButtonSetting cancelKnockback;
    public static ButtonSetting bidirectional;
    public static ButtonSetting breadcrumbs;
    public static ButtonSetting spawnFake;
    public static ButtonSetting autoSend;
    public static SliderSetting sendThreshold;
    public static ButtonSetting showBlinkTicks;
    public static ButtonSetting legit;

    public static volatile boolean blinking;
    public static int textTicks;
    public static int choked;
    public static String text;
    private static float halfWidth;
    private static long startedAt;
    private static long stoppedAt;
    private static long legitDeadline;
    public static EntityOtherPlayerMP ghost;

    private static final List<double[]> trail = new ArrayList<double[]>();
    private static final Object LOCK = new Object();
    private static final List<Packet<?>> incoming = new ArrayList<Packet<?>>();
    private static volatile boolean replaying;

    public BlinkModule(int key) {
        super("Blink", Category.network, key);
        instance = this;
    }

    @Override
    public void link() {
        cancelKnockback = (ButtonSetting) ModuleManager.setting(this, "Cancel knockback");
        bidirectional = (ButtonSetting) ModuleManager.setting(this, "Bidirectional");
        breadcrumbs = (ButtonSetting) ModuleManager.setting(this, "Breadcrumbs");
        spawnFake = (ButtonSetting) ModuleManager.setting(this, "Spawn fake");
        autoSend = (ButtonSetting) ModuleManager.setting(this, "Auto send");
        sendThreshold = (SliderSetting) ModuleManager.setting(this, "Send threshold");
        showBlinkTicks = (ButtonSetting) ModuleManager.setting(this, "Show blink ticks");
        legit = (ButtonSetting) ModuleManager.setting(this, "Legit");
    }

    private static boolean legitOn() {
        return legit != null && legit.isToggled();
    }

    @Override
    public boolean canBeEnabled() {
        if (blinking) {
            return false;
        }
        if (Minecraft.func_71410_x().func_71356_B()) {
            Chat.moduleMessage(this, "&cCan't enable in singleplayer.");
            return false;
        }
        return true;
    }

    @Override
    public void onEnable() {
        Minecraft mc = Minecraft.func_71410_x();
        trail.clear();
        synchronized (LOCK) {
            incoming.clear();
        }
        choked = 0;
        setBlinking(true);
        if (spawnFake != null && spawnFake.enabled && mc.field_71441_e != null && mc.field_71439_g != null) {
            ghost = new EntityOtherPlayerMP((World) mc.field_71441_e, mc.field_71439_g.func_146103_bH());
            ghost.func_145769_d(-170);
            ghost.func_82149_j((Entity) mc.field_71439_g);
        }
    }

    @Override
    public void onDisable() {
        setBlinking(false);
        replayIncoming();
        ghost = null;
        trail.clear();
    }

    @Override
    public void guiButtonToggled(ButtonSetting setting) {
        if (setting != spawnFake || !this.isEnabled()) {
            return;
        }
        if (setting.enabled) {
            Minecraft mc = Minecraft.func_71410_x();
            if (ghost == null && mc != null && mc.field_71441_e != null && mc.field_71439_g != null) {
                ghost = new EntityOtherPlayerMP((World) mc.field_71441_e, mc.field_71439_g.func_146103_bH());
                ghost.func_145769_d(-170);
                ghost.func_82149_j((Entity) mc.field_71439_g);
            }
        } else {
            ghost = null;
        }
    }

    @Override
    public void onPacketHeld(Packet<?> packet) {
        if (!blinking) {
            return;
        }
        choked++;
        Minecraft mc = Minecraft.func_71410_x();
        if (packet instanceof C03PacketPlayer && mc.field_71439_g != null) {
            if (breadcrumbs != null && breadcrumbs.enabled && choked % 2 == 0) {
                if (trail.isEmpty()) {
                    startTrail(mc, packet);
                } else {
                    trail.add(new double[] {mc.field_71439_g.field_70165_t, mc.field_71439_g.field_70163_u,
                            mc.field_71439_g.field_70161_v});
                    if (trail.size() > 120) {
                        trail.remove(0);
                    }
                }
            }
        }
        if (autoSend != null && autoSend.enabled && sendThreshold != null) {
            double limit = sendThreshold.getInput();
            if (legitOn()) {
                limit *= Legit.spread(0.20);
                // Legit: never hold a large burst of packets.
                limit = Math.min(limit, 20.0);
            }
            if (limit > 0.0 && (double) choked >= limit) {
                instance.disable();
            }
        }
    }

    private static void startTrail(Minecraft mc, Packet<?> packet) {
        if (trail.isEmpty()) {
            trail.add(new double[] {mc.field_71439_g.field_70165_t, mc.field_71439_g.field_70163_u,
                    mc.field_71439_g.field_70161_v});
        }
    }

    @Override
    public void onPacketQueueTick() {
        if (blinking && legitOn() && instance != null
                && System.currentTimeMillis() >= legitDeadline) {
            instance.disable();
            return;
        }
        textTicks++;
        text = String.valueOf(textTicks);
        halfWidth = (float) Minecraft.func_71410_x().field_71466_p.func_78256_a(text) / 2.0f - 0.5f;
    }

    @Override
    public boolean isBlinking() {
        return blinking;
    }

    @Override
    public String getInfo() {
        return String.valueOf(choked);
    }

    @SubscribeEvent
    public void onRenderWorld(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.func_71410_x();
        if (!Chat.inWorld()) {
            return;
        }
        if (SettingsModule.hideFirstPersonSelfEsp.enabled && mc.field_71474_y.field_74320_O == 0) {
            return;
        }
        EntityOtherPlayerMP g = ghost;
        if (g != null) {
            Render3D.entityBox((Entity) g, 2, Theme.defaultTheme.getRGB(0.0), event.partialTicks);
        }
        if (breadcrumbs == null || !breadcrumbs.enabled || trail.isEmpty()) {
            return;
        }
        RenderManager rm = mc.func_175598_ae();
        double rx = rm.field_78730_l;
        double ry = rm.field_78731_m;
        double rz = rm.field_78728_n;
        for (int i = 0; i < trail.size(); i++) {
            double[] p = trail.get(i);
            AxisAlignedBB box = new AxisAlignedBB(p[0] - 0.1 - rx, p[1] - ry, p[2] - 0.1 - rz,
                    p[0] + 0.1 - rx, p[1] - ry + 0.2, p[2] + 0.1 - rz);
            if (i == 0) {
                Render3D.filledBox(box, 1.0f, 1.0f, 0.0f, 0.6f);
            } else {
                Render3D.filledBox(box, 1.0f, 0.0f, 0.0f, 0.4f);
            }
        }
    }

    public static void setBlinking(boolean value) {
        if (value) {
            if (!blinking) {
                blinking = true;
                startedAt = System.currentTimeMillis();
                legitDeadline = legitOn()
                        ? startedAt + 300L + (long) (Math.random() * 700.0)
                        : 0L;
                textTicks = 0;
                PacketQueue.open();
            }
        } else if (blinking) {
            blinking = false;
            stoppedAt = System.currentTimeMillis();
            legitDeadline = 0L;
            PacketQueue.close();
        }
    }

    /**
     * Holds incoming packets while blinking in Bidirectional mode.
     *
     * @return true when the packet must not be processed now.
     */
    public static boolean hookReceive(Packet packet, INetHandler handler) {
        if (replaying || !blinking || bidirectional == null || !bidirectional.enabled) {
            return false;
        }
        try {
            synchronized (LOCK) {
                incoming.add(packet);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void replayIncoming() {
        List<Packet<?>> copy;
        synchronized (LOCK) {
            if (incoming.isEmpty()) {
                return;
            }
            copy = new ArrayList<Packet<?>>(incoming);
            incoming.clear();
        }
        replaying = true;
        try {
            for (Packet<?> packet : copy) {
                try {
                    PacketUtils.receive(packet);
                } catch (Throwable ignored) {
                    // Never let a replay error stop the game loop.
                }
            }
        } finally {
            replaying = false;
        }
    }

    public static void renderTicks() {
        if (showBlinkTicks == null || !BlinkModule.showBlinkTicks.enabled || text == null) {
            return;
        }
        int alpha;
        Minecraft mc = Minecraft.func_71410_x();
        long now = System.currentTimeMillis();
        if (blinking) {
            long elapsed = now - startedAt;
            alpha = elapsed < 125L ? (int) ((float) elapsed / 125.0f * 240.0f) : 240;
        } else {
            long elapsed = now - stoppedAt;
            if (elapsed < 125L) {
                alpha = (int) (240.0f - (float) elapsed / 125.0f * 240.0f);
            } else {
                alpha = 0;
                text = null;
            }
        }
        if (alpha > 0) {
            float x = (float) RenderUtils.scaledWidth / 2.0f - halfWidth;
            float y = (float) RenderUtils.scaledHeight / 2.0f + 9.0f;
            GlStateManager.func_179147_l();
            GlStateManager.func_179120_a(770, 771, 1, 0);
            mc.field_71466_p.func_175065_a(text, x, y,
                    RenderUtils.withAlpha(Theme.defaultTheme.getRGB(0.0), RenderUtils.clampAlpha(alpha)), true);
            GlStateManager.func_179084_k();
        }
    }
}
