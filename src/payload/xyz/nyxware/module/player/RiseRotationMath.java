package xyz.nyxware.module.player;

import net.minecraft.util.MathHelper;

/** Rotation math helper used by the Rise Telly scaffold mode. */
public final class RiseRotationMath {
    private RiseRotationMath() {
    }

    public static float snapYaw(float yaw) {
        return (float) Math.round(MathHelper.func_76142_g(yaw) / 45.0f) * 45.0f;
    }

    public static float approach(float value, float target, float limit) {
        return value + MathHelper.func_76131_a(MathHelper.func_76142_g(target - value), -limit, limit);
    }

    public static double step(float sensitivity) {
        float factor = sensitivity * 0.6f + 0.2f;
        return (double) (factor * factor * factor * 8.0f) * 0.15;
    }

    public static void quantize(float yaw, float pitch, float baseYaw, float basePitch, float sensitivity, float[] result) {
        quantize(yaw, pitch, baseYaw, basePitch, sensitivity, Math.random(), result);
    }

    public static void quantize(float yaw, float pitch, float baseYaw, float basePitch, float sensitivity, double jitter, float[] result) {
        float factor = (float) ((double) sensitivity * (1.0 + jitter / 1000000.0) * (double) 0.6f + (double) 0.2f);
        double step = (double) (factor * factor * factor * 8.0f) * 0.15;
        result[0] = baseYaw + (float) ((double) Math.round((double) (yaw - baseYaw) / step) * step);
        result[1] = MathHelper.func_76131_a((float) (basePitch + (float) ((double) Math.round((double) (pitch - basePitch) / step) * step)), -90.0f, 90.0f);
    }

    public static void smooth(float yaw, float pitch, float previousYaw, float previousPitch, double speed, float baseYaw, float basePitch, float sensitivity, float[] result) {
        smooth(yaw, pitch, previousYaw, previousPitch, speed, baseYaw, basePitch, sensitivity,
                Math.random(), Math.random(), Math.random(), Math.random(), result);
    }

    private static void smooth(float yaw, float pitch, float previousYaw, float previousPitch, double speed, float baseYaw, float basePitch, float sensitivity, double speedJitter, double yawJitter, double pitchJitter, double gcdJitter, float[] result) {
        double dy = MathHelper.func_76142_g(yaw - previousYaw);
        double dp = pitch - previousPitch;
        double distance = Math.sqrt(dy * dy + dp * dp);
        double limit = speed * 36.0 + speedJitter;
        if (distance < 1.0E-4) {
            result[0] = previousYaw;
            result[1] = previousPitch;
            return;
        }
        float nextYaw = previousYaw + (float) MathHelper.func_151237_a(dy, -limit * Math.abs(dy / distance), limit * Math.abs(dy / distance));
        float nextPitch = previousPitch + (float) MathHelper.func_151237_a(dp, -limit * Math.abs(dp / distance), limit * Math.abs(dp / distance));
        nextYaw += (float) ((yawJitter - 0.5) / 1000.0);
        nextPitch += (float) ((pitchJitter - 0.5) / 1000.0);
        quantize(nextYaw, nextPitch, baseYaw, basePitch, sensitivity, gcdJitter, result);
    }
}
