package xyz.nyxware.client;

import java.util.ArrayList;
import java.util.Random;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.setting.ButtonSetting;
import xyz.nyxware.module.setting.Setting;
import xyz.nyxware.util.RotationManager;
import xyz.nyxware.util.RotationUtils;

/**
 * Shared "Legit" mode for the modules that have their own source here.
 *
 * Only modules with source have the "Legit" toggle in modules.json, and each
 * of them reads the toggle directly to change its own behavior.  Modules
 * without the toggle default to off, so the shared rotation humanizer below
 * runs only for the modules that really expose the setting.
 */
public final class Legit {
    private static final Random RNG = new Random();
    private static Module noiseModule;
    private static float noiseYaw;
    private static float noisePitch;

    private Legit() {
    }

    /** Reads the "Legit" toggle of a module. Defaults to false when missing. */
    public static boolean on(Module module) {
        if (module == null) {
            return false;
        }
        return on(module.getSettings());
    }

    /** Reads the "Legit" toggle from a settings list. */
    public static boolean on(ArrayList<Setting> settings) {
        if (settings == null) {
            return false;
        }
        for (Setting setting : settings) {
            if (setting instanceof ButtonSetting && "Legit".equals(setting.name)) {
                return ((ButtonSetting) setting).isToggled();
            }
        }
        return false;
    }

    /** Checks the "Legit" toggle of a module by name. */
    public static boolean on(String name) {
        return on(ModuleAccess.get(name));
    }

    /**
     * Humanizes a rotation from a module: a small aim drift that follows a
     * smooth random walk (so it does not look like white-noise shaking), plus
     * the mouse sensitivity grid. Called from RotationManager.request for
     * every module that uses the shared rotation system.
     */
    public static float[] rotation(Module module, float[] rotation) {
        if (rotation == null || !on(module)) {
            return rotation;
        }
        if (module != noiseModule) {
            noiseModule = module;
            noiseYaw = 0.0f;
            noisePitch = 0.0f;
        }
        // Small target offset from a normal distribution, clamped so the aim
        // never drifts far from the real target.
        float targetYaw = clamp((float) (RNG.nextGaussian() * 0.10), -0.30f, 0.30f);
        float targetPitch = clamp((float) (RNG.nextGaussian() * 0.06), -0.18f, 0.18f);
        noiseYaw += (targetYaw - noiseYaw) * 0.35f;
        noisePitch += (targetPitch - noisePitch) * 0.35f;
        float yaw = rotation[0] + noiseYaw;
        float pitch = rotation[1] + noisePitch;
        float[] fixed = RotationUtils.fixSensitivity(yaw, pitch,
                RotationManager.lastYaw, RotationManager.lastPitch);
        rotation[0] = fixed[0];
        rotation[1] = fixed[1];
        return rotation;
    }

    private static float clamp(float value, float min, float max) {
        return value < min ? min : (value > max ? max : value);
    }

    /** Random value in [-amount, amount]. */
    public static double jitter(double amount) {
        return (RNG.nextDouble() - 0.5) * 2.0 * amount;
    }

    /** Random factor in [1 - pct, 1 + pct]. */
    public static double spread(double percentage) {
        return 1.0 + (RNG.nextDouble() - 0.5) * 2.0 * percentage;
    }

    /** Small indirection so module lookup failures never break a module. */
    private static final class ModuleAccess {
        static Module get(String name) {
            try {
                return xyz.nyxware.module.ModuleManager.get(name);
            } catch (Throwable t) {
                return null;
            }
        }
    }
}
