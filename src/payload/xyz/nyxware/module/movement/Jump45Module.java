package xyz.nyxware.module.movement;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xyz.nyxware.client.Sounds;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.util.ItemUtils;
import xyz.nyxware.util.PacketUtils;
import xyz.nyxware.util.PlayerUtils;

/**
 * 45 Jump, the same rotation as the old module: while sprint-jumping with no
 * strafe keys, the yaw is offset by 45 degrees, which gives about 2% more
 * jump distance.
 *
 * Fixes over the old version: null checks on the client and player, no
 * rotation while a screen is open, and the head yaw is always restored after
 * the click raycast.
 */
public class Jump45Module extends Module {
    public static Jump45Module instance;
    public static ButtonSetting flying;
    public static ButtonSetting holdingBlocks;
    public static ButtonSetting holdingBow;
    public static ButtonSetting holdingThrowable;
    public static ButtonSetting holdingRod;
    public static ButtonSetting inLiquid;
    public static ButtonSetting targeting;
    public static boolean rotating;
    private static float offset;

    public Jump45Module(int key) {
        super("45 Jump", Category.movement, key);
        instance = this;
    }

    @Override
    public void link() {
        flying = (ButtonSetting) ModuleManager.setting(this, "Flying");
        holdingBlocks = (ButtonSetting) ModuleManager.setting(this, "Holding blocks");
        holdingBow = (ButtonSetting) ModuleManager.setting(this, "Holding bow");
        holdingThrowable = (ButtonSetting) ModuleManager.setting(this, "Holding throwable");
        holdingRod = (ButtonSetting) ModuleManager.setting(this, "Holding rod");
        inLiquid = (ButtonSetting) ModuleManager.setting(this, "In liquid");
        targeting = (ButtonSetting) ModuleManager.setting(this, "Targeting");
    }

    @Override
    public void onDisable() {
        rotating = false;
    }

    @Override
    public float[] getRotations(float yaw, float pitch) {
        Minecraft mc = Minecraft.func_71410_x();
        EntityPlayerSP player = mc == null ? null : mc.field_71439_g;
        if (player == null || !shouldRotate()) {
            rotating = false;
            return null;
        }
        if (!rotating) {
            rotating = true;
            offset = 45.0f + Sounds.random(-0.3f, 0.3f);
        }
        return new float[] {player.field_70177_z + offset, player.field_70125_A};
    }

    private static boolean shouldRotate() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null || mc.field_71441_e == null
                || mc.field_71462_r != null || mc.field_71474_y == null) {
            return false;
        }
        EntityPlayerSP player = mc.field_71439_g;
        // Only during a sprint jump.
        if (player.field_70122_E || !player.func_70051_ag()) {
            return false;
        }
        if (!PacketUtils.noInteractionOrBreak()) {
            return false;
        }
        float strafe = 0.0f;
        if (mc.field_71474_y.field_74370_x.func_151470_d()) {
            strafe += 1.0f;
        }
        if (mc.field_71474_y.field_74366_z.func_151470_d()) {
            strafe -= 1.0f;
        }
        if (strafe != 0.0f) {
            return false;
        }
        if (flying != null && flying.enabled && player.field_71075_bZ.field_75100_b) {
            return false;
        }
        if (inLiquid != null && inLiquid.enabled && PlayerUtils.inLiquid()) {
            return false;
        }
        ItemStack held = player.func_70694_bm();
        Item item = held == null ? null : held.func_77973_b();
        if (item != null) {
            if (holdingBlocks != null && holdingBlocks.enabled && ItemUtils.isScaffoldBlock(held)) {
                return false;
            }
            if (holdingBow != null && holdingBow.enabled && item == Items.field_151031_f) {
                return false;
            }
            if (holdingThrowable != null && holdingThrowable.enabled && ItemUtils.isThrowable(held)) {
                return false;
            }
            if (holdingRod != null && holdingRod.enabled && item == Items.field_151112_aM) {
                return false;
            }
        }
        if (targeting != null && targeting.enabled && PlayerUtils.targetMatches(2)) {
            return false;
        }
        return true;
    }

    @SubscribeEvent
    public void onMouse(MouseEvent event) {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null || mc.field_71460_t == null
                || mc.field_71462_r != null || !rotating) {
            return;
        }
        if (!event.buttonstate || (event.button != 0 && event.button != 1)) {
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        float oldHeadYaw = player.field_70759_as;
        try {
            // Raycast with the real yaw so clicks land on the crosshair target.
            player.field_70759_as = player.field_70177_z;
            mc.field_71460_t.func_78473_a(1.0f);
            if (mc.field_71476_x == null || mc.field_71476_x.field_72313_a
                    == MovingObjectPosition.MovingObjectType.MISS) {
                player.field_70759_as = oldHeadYaw;
            }
        } finally {
            // Never leave the head yaw changed after the click.
            player.field_70759_as = oldHeadYaw;
        }
    }
}
