package xyz.nyxware.module.movement;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.potion.Potion;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import xyz.nyxware.client.Chat;
import xyz.nyxware.client.Overlay;
import xyz.nyxware.event.MotionEvent;
import xyz.nyxware.gui.SprintTextEditor;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.util.KeyUtils;
import xyz.nyxware.util.PlayerUtils;
import xyz.nyxware.util.RenderUtils;

/**
 * Sprint, rewritten from the reference combat Sprint module.
 *
 * Holds the vanilla sprint key while the module is enabled. The key is only
 * pressed when the player can actually sprint: no screen is open, Scaffold is
 * not placing, the player is not colliding horizontally and is not already
 * sprinting. Pressing the real key binding makes the vanilla player update
 * start sprinting, so the client gets the normal sprint speed boost.
 *
 * The old text overlay, text command support and Disable backwards setting
 * stay so the existing config and HUD editor keep working.
 */
public class SprintModule extends Module {
    public static SprintModule instance;
    public static ButtonSetting editPosition;
    public static ButtonSetting disableBackwards;
    public static ButtonSetting displayText;
    public static ButtonSetting rainbow;
    public static ButtonSetting cancelInvis;
    public static String text = "[Sprint (Toggled)]";
    public static int posX = 5;
    public static int posY = 5;
    private static boolean stopBackwards;
    public static boolean sprinting;

    public SprintModule(int key) {
        super("Sprint", Category.movement, key);
        instance = this;
    }

    @Override
    public void link() {
        editPosition = (ButtonSetting) ModuleManager.setting(this, "Edit text position");
        disableBackwards = (ButtonSetting) ModuleManager.setting(this, "Disable backwards");
        displayText = (ButtonSetting) ModuleManager.setting(this, "Display text");
        rainbow = (ButtonSetting) ModuleManager.setting(this, "Rainbow");
        cancelInvis = (ButtonSetting) ModuleManager.setting(this, "Cancel Invis");
    }

    private static Minecraft mc() {
        return Minecraft.func_71410_x();
    }

    @Override
    public void guiButtonToggled(ButtonSetting setting) {
        if (setting == editPosition) {
            Minecraft mc = mc();
            if (mc != null) {
                mc.func_147108_a(new SprintTextEditor());
            }
        }
    }

    public static void setText(String value) {
        text = Chat.color(value);
    }

    public static String storedText() {
        return text == null ? "" : text.replace("\u00a7", "&");
    }

    /** Releases the sprint key and stops sprinting, unless the key is really held. */
    private static void stop() {
        Minecraft mc = mc();
        if (mc == null || mc.field_71439_g == null || mc.field_71474_y == null) {
            return;
        }
        KeyBinding key = mc.field_71474_y.field_151444_V;
        if (key == null || KeyUtils.isDown(key)) {
            return;
        }
        KeyBinding.func_74510_a(key.func_151463_i(), false);
        resetSprintToggleTimer(mc.field_71439_g);
        mc.field_71439_g.func_70031_b(false);
    }

    /** Sets the vanilla sprint toggle timer to zero without the mixin accessor. */
    private static void resetSprintToggleTimer(EntityPlayerSP player) {
        try {
            java.lang.reflect.Field field;
            try {
                field = EntityPlayerSP.class.getDeclaredField("field_71156_d");
            } catch (NoSuchFieldException e) {
                field = EntityPlayerSP.class.getDeclaredField("sprintToggleTimer");
            }
            field.setAccessible(true);
            field.setInt(player, 0);
        } catch (Throwable ignored) {
        }
    }

    private static boolean scaffoldActive() {
        Module scaffold = ModuleManager.get("Scaffold");
        return scaffold != null && scaffold.isEnabled() && scaffold.isScaffolding();
    }

    /**
     * Own Forge tick path.  The old Hooks pre-update dispatch depends on the
     * Mixin into EntityPlayerSP, which is skipped when the player class is
     * already loaded at injection time.  This handler is registered on the
     * Forge bus with the module itself, so it always runs before the next
     * player update and does not need any Mixin.
     */
    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event == null || event.phase != TickEvent.Phase.START || !isEnabled()) {
            return;
        }
        try {
            tickSprint();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onPreUpdate() {
        tickSprint();
    }

    private static void tickSprint() {
        Minecraft mc = mc();
        if (mc == null || mc.field_71439_g == null || mc.field_71441_e == null
                || mc.field_71474_y == null) {
            sprinting = false;
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        sprinting = false;
        if (mc.field_71462_r != null) {
            return;
        }
        if (stopBackwards) {
            stopBackwards = false;
            stop();
            return;
        }
        KeyBinding sprintKey = mc.field_71474_y.field_151444_V;
        if (sprintKey == null) {
            return;
        }
        if (cancelInvis != null && cancelInvis.isToggled()
                && player.func_70644_a(Potion.field_76441_p)) {
            return;
        }
        boolean scaffolding = scaffoldActive();
        boolean shouldStartSprinting = !scaffolding
                && !player.field_70123_F
                && !player.func_70051_ag();
        if (!sprintKey.func_151470_d() && shouldStartSprinting) {
            KeyBinding.func_74510_a(sprintKey.func_151463_i(), true);
        }
        boolean movingForward = player.field_71158_b != null
                && player.field_71158_b.field_78900_b >= 0.8F;
        if (shouldStartSprinting && movingForward) {
            player.func_70031_b(true);
        }
        sprinting = !scaffolding && (sprintKey.func_151470_d() || player.func_70051_ag());
    }

    @Override
    public void onPreMotion(MotionEvent event) {
        if (disableBackwards == null || !disableBackwards.isToggled() || event == null) {
            return;
        }
        Minecraft mc = mc();
        if (mc == null || mc.field_71439_g == null) {
            return;
        }
        if (scaffoldActive()) {
            return;
        }
        if (PlayerUtils.direction(event).backward) {
            stopBackwards = true;
        }
    }

    @Override
    public void onDisable() {
        stopBackwards = false;
        sprinting = false;
        stop();
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        Minecraft mc = mc();
        if (event.phase != TickEvent.Phase.END || displayText == null
                || !displayText.isToggled() || mc == null || mc.field_71466_p == null
                || !Overlay.canRender()) {
            return;
        }
        int color = rainbow != null && rainbow.isToggled()
                ? RenderUtils.rainbow(2L, 0L) : -1;
        mc.field_71466_p.func_175063_a(text == null ? "" : text,
                (float) posX, (float) posY, color);
    }
}
