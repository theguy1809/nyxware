package xyz.nyxware.module.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.potion.PotionEffect;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.Setting;
import xyz.nyxware.module.setting.SliderSetting;

/**
 * Fullbright, ported from the reference source render Fullbright module.
 *
 * Two modes: Gamma (raises the game brightness to 10) and Night Vision (adds
 * a client side night vision effect). In Gamma mode the brightness can fade
 * in and out.
 */
public class FullbrightModule extends Module {
    private static final String S_MODE = "Mode";
    private static final String S_FADE = "Fade";
    private static final int MODE_NIGHT_VISION = 0;
    private static final int MODE_GAMMA = 1;
    private static final int NIGHT_VISION_ID = 16;
    private static final float MAX_GAMMA = 10.0f;
    private static final float FADE_STEP = 0.4f;

    private float originalGamma = -1.0f;
    private float currentGamma;
    private boolean fadingIn;
    private boolean fadingOut;
    private long lastFadeMs;
    private int lastMode = -1;

    public FullbrightModule(int key) {
        super("Fullbright", Category.render, key);
        this.lite = false;
    }

    private int modeIndex() {
        for (Setting setting : this.settings) {
            if (S_MODE.equals(setting.name) && setting instanceof SliderSetting) {
                return (int) Math.round(((SliderSetting) setting).value);
            }
        }
        return MODE_NIGHT_VISION;
    }

    private boolean fadeEnabled() {
        for (Setting setting : this.settings) {
            if (S_FADE.equals(setting.name) && setting instanceof ButtonSetting) {
                return ((ButtonSetting) setting).enabled;
            }
        }
        return false;
    }

    private static float getGamma() {
        return Minecraft.func_71410_x().field_71474_y.field_74333_Y;
    }

    private static void setGamma(float gamma) {
        Minecraft.func_71410_x().field_71474_y.field_74333_Y = gamma;
    }

    @Override
    public void onEnable() {
        // Keep the saved gamma while a fade-out is still running.
        if (!this.fadingOut) {
            this.originalGamma = getGamma();
        }
        this.fadingOut = false;
        this.fadingIn = false;
        this.lastFadeMs = System.currentTimeMillis();
        this.lastMode = this.modeIndex();
        if (!this.fadeEnabled()) {
            setGamma(MAX_GAMMA);
        } else if (!this.fadingOut) {
            this.currentGamma = this.originalGamma;
            this.fadingIn = true;
        }
    }

    @Override
    public void onDisable() {
        Minecraft mc = Minecraft.func_71410_x();
        EntityPlayerSP player = mc == null ? null : mc.field_71439_g;
        int mode = this.modeIndex();
        if (player != null) {
            player.func_82170_o(NIGHT_VISION_ID);
        }
        // Always restore the saved brightness. The fade-out path calls this
        // again after it has already restored gamma.
        if (this.originalGamma != -1.0f) {
            setGamma(this.originalGamma);
        }
        this.fadingOut = false;
        this.fadingIn = false;
        this.lastMode = -1;
    }

    @Override
    public void disable() {
        // In Gamma mode with fade, fade the brightness out first, then disable.
        if (this.fadeEnabled() && this.modeIndex() == MODE_GAMMA && this.isEnabled() && !this.fadingOut) {
            this.fadingOut = true;
            this.fadingIn = false;
            this.lastFadeMs = System.currentTimeMillis();
            return;
        }
        super.disable();
    }

    @Override
    public void onUpdate() {
        Minecraft mc = Minecraft.func_71410_x();
        if (mc == null || mc.field_71439_g == null) {
            return;
        }
        EntityPlayerSP player = mc.field_71439_g;
        int mode = this.modeIndex();
        if (this.lastMode != -1 && mode != this.lastMode) {
            if (mode == MODE_GAMMA) {
                player.func_82170_o(NIGHT_VISION_ID);
                // Start the gamma effect again after Night Vision.
                if (this.fadeEnabled()) {
                    this.currentGamma = getGamma();
                    this.fadingIn = true;
                    this.fadingOut = false;
                    this.lastFadeMs = System.currentTimeMillis();
                } else {
                    this.fadingIn = false;
                    setGamma(MAX_GAMMA);
                }
            } else {
                if (this.originalGamma != -1.0f) {
                    setGamma(this.originalGamma);
                }
                this.fadingIn = false;
                this.fadingOut = false;
            }
        }
        this.lastMode = mode;
        if (mode == MODE_NIGHT_VISION) {
            player.func_70690_d(new PotionEffect(NIGHT_VISION_ID, 5220, 0));
            this.fadingIn = false;
        }
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        if (this.modeIndex() != MODE_GAMMA || !this.fadeEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - this.lastFadeMs < 10L) {
            return;
        }
        this.lastFadeMs = now;
        if (this.fadingIn && this.currentGamma < MAX_GAMMA) {
            this.currentGamma += FADE_STEP;
            if (this.currentGamma >= MAX_GAMMA) {
                setGamma(MAX_GAMMA);
                this.fadingIn = false;
            } else {
                setGamma(this.currentGamma);
            }
        }
        if (this.fadingOut && this.currentGamma >= this.originalGamma) {
            this.currentGamma -= FADE_STEP;
            if (this.currentGamma <= this.originalGamma) {
                setGamma(this.originalGamma);
                this.fadingOut = false;
                super.disable();
            } else {
                setGamma(this.currentGamma);
            }
        }
    }
}
