package xyz.nyxware.module.player;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MovingObjectPosition;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.SliderSetting;
import xyz.nyxware.util.BlockUtils;
import xyz.nyxware.util.ItemUtils;
import xyz.nyxware.util.PlayerUtils;

/**
 * AutoTool: swaps to the best tool for the block under the crosshair while
 * mining, then swaps back to the previous slot when the block is released.
 * Replaces the old module with a clean implementation that uses the same
 * settings, so saved configs and the other modules that read previousSlot
 * keep working.
 */
public class AutoToolModule extends Module {
    public static SliderSetting hoverDelay;
    public static ButtonSetting disableOnInteractable;
    public static ButtonSetting disableHoldingBlocks;
    public static ButtonSetting disableRightClick;
    public static ButtonSetting enableHoldingTools;
    public static ButtonSetting enableSneaking;
    public static ButtonSetting requireMouseDown;
    public static ButtonSetting spoofItem;
    public static ButtonSetting swapToPrevious;
    public static int previousSlot = -1;

    private boolean swapped;
    private long hoverTicks;
    private int lastPosX = Integer.MIN_VALUE;
    private int lastPosY = Integer.MIN_VALUE;
    private int lastPosZ = Integer.MIN_VALUE;

    public AutoToolModule(int key) {
        super("AutoTool", Category.player, key);
    }

    @Override
    public void link() {
        hoverDelay = (SliderSetting)ModuleManager.setting(this, "Hover delay");
        disableOnInteractable = (ButtonSetting)ModuleManager.setting(this, "Disable on interactable");
        disableHoldingBlocks = (ButtonSetting)ModuleManager.setting(this, "Disable while holding blocks");
        disableRightClick = (ButtonSetting)ModuleManager.setting(this, "Disable while right click");
        enableHoldingTools = (ButtonSetting)ModuleManager.setting(this, "Enable when holding tools");
        enableSneaking = (ButtonSetting)ModuleManager.setting(this, "Enable when sneaking");
        requireMouseDown = (ButtonSetting)ModuleManager.setting(this, "Require mouse down");
        spoofItem = (ButtonSetting)ModuleManager.setting(this, "Spoof item");
        swapToPrevious = (ButtonSetting)ModuleManager.setting(this, "Swap to previous slot");
    }

    @Override
    public void onUpdate() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null || mc.field_71441_e == null) {
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        if (!mc.field_71415_G || mc.field_71462_r != null
                || ScaffoldModule.active || AutoBlockinModule.active) {
            reset();
            return;
        }
        if (disableHoldingBlocks != null && disableHoldingBlocks.isToggled()
                && PlayerUtils.holdingScaffoldBlock()) {
            reset();
            return;
        }
        if (requireMouseDown != null && requireMouseDown.isToggled() && !attackDown(mc)) {
            reset();
            return;
        }
        if (disableRightClick != null && disableRightClick.isToggled() && Mouse.isButtonDown(1)) {
            reset();
            return;
        }
        if (enableSneaking != null && enableSneaking.isToggled() && !player.func_70093_af()) {
            reset();
            return;
        }
        if (enableHoldingTools != null && enableHoldingTools.isToggled() && !PlayerUtils.holdingTool()) {
            reset();
            return;
        }
        MovingObjectPosition mop = mc.field_71476_x;
        if (mop == null || mop.field_72313_a != MovingObjectPosition.MovingObjectType.BLOCK
                || mop.func_178782_a() == null) {
            reset();
            return;
        }
        BlockPos pos = mop.func_178782_a();
        IBlockState state = mc.field_71441_e.func_180495_p(pos);
        Block block = state == null ? null : state.func_177230_c();
        if (block == null) {
            reset();
            return;
        }
        if (disableOnInteractable != null && disableOnInteractable.isToggled()
                && BlockUtils.isInteractable(block)) {
            reset();
            return;
        }
        if (pos.func_177958_n() != lastPosX || pos.func_177956_o() != lastPosY
                || pos.func_177952_p() != lastPosZ) {
            lastPosX = pos.func_177958_n();
            lastPosY = pos.func_177956_o();
            lastPosZ = pos.func_177952_p();
            hoverTicks = 0;
        }
        ++hoverTicks;
        if (hoverDelay != null && !hoverDelay.isAtMin()
                && (double)hoverTicks < hoverDelay.getInput()) {
            // The hover delay is still counting. Keep the tool in hand.
            return;
        }
        int current = player.field_71071_by.field_70461_c;
        int best = bestToolSlot(player, block);
        if (best < 0 || best == current) {
            return;
        }
        if (!swapped) {
            // Record the old slot for both the swap back and "Spoof item".
            previousSlot = current;
        }
        swapped = true;
        PlayerUtils.setSlot(best, true);
    }

    @Override
    public void onDisable() {
        hoverTicks = 0;
        lastPosX = Integer.MIN_VALUE;
        lastPosY = Integer.MIN_VALUE;
        lastPosZ = Integer.MIN_VALUE;
        reset();
    }

    @Override
    public int spoofedSlot() {
        return previousSlot;
    }

    private static boolean attackDown(Minecraft mc) {
        if (mc.field_71474_y == null || mc.field_71474_y.field_74312_F == null) {
            return Mouse.isButtonDown(0);
        }
        int code = mc.field_71474_y.field_74312_F.func_151463_i();
        if (code < 0) {
            return Mouse.isButtonDown(code + 100);
        }
        return code != 0 && Keyboard.isKeyDown(code);
    }

    private static int bestToolSlot(EntityPlayerSP player, Block block) {
        int best = -1;
        double bestScore = 1.0;
        for (int i = 0; i < 9; ++i) {
            ItemStack stack = player.field_71071_by.func_70301_a(i);
            if (stack == null) {
                continue;
            }
            double score = ItemUtils.digSpeed(stack, block);
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private void reset() {
        swapBack();
        swapped = false;
        hoverTicks = 0;
        lastPosX = Integer.MIN_VALUE;
        lastPosY = Integer.MIN_VALUE;
        lastPosZ = Integer.MIN_VALUE;
    }

    public static void swapBack() {
        if (previousSlot == -1) {
            return;
        }
        int slot = previousSlot;
        previousSlot = -1;
        if (swapToPrevious != null && swapToPrevious.isToggled()) {
            PlayerUtils.setSlot(slot, true);
        }
    }
}
