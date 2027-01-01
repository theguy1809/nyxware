package xyz.nyxware.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.util.Timer;

/**
 * Mixin-free replacements for the client's mixin interface calls.
 *
 * The client jar calls an accessor interface (IEntityPlayerSP, IMinecraft,
 * IPlayerControllerMP) on game objects that only implement it when the Mixin
 * transformer ran.  When the game classes were already loaded at injection
 * time the interfaces are missing and the casts fail.  PatchClient rewrites
 * every interface call in the client jar to a static call into this class,
 * which reaches the same vanilla private members through reflection.
 */
public final class Compat {
    private static Field timerField;
    private static Method clickMouseMethod;
    private static Method rightClickMouseMethod;
    private static Method syncPlayItemMethod;

    private static Field sprintStateField;
    private static Field sneakStateField;
    private static Field lastPosXField;
    private static Field lastPosYField;
    private static Field lastPosZField;
    private static Field lastYawField;
    private static Field lastPitchField;
    private static Field positionTicksField;
    private static Field sprintToggleField;

    private Compat() {
    }

    // ---- IMinecraft ----

    public static Timer getTimer(Object mc) {
        if (mc == null) {
            return null;
        }
        try {
            if (timerField == null) {
                timerField = accessible(Minecraft.class, "field_71428_T", "timer");
            }
            return (Timer) timerField.get(mc);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void invokeClickMouse(Object mc) {
        if (mc == null) {
            return;
        }
        try {
            if (clickMouseMethod == null) {
                clickMouseMethod = method(Minecraft.class, "func_147116_af", "clickMouse");
            }
            clickMouseMethod.invoke(mc);
        } catch (Throwable ignored) {
        }
    }

    public static void invokeRightClickMouse(Object mc) {
        if (mc == null) {
            return;
        }
        try {
            if (rightClickMouseMethod == null) {
                rightClickMouseMethod = method(Minecraft.class, "func_147121_ag", "rightClickMouse");
            }
            rightClickMouseMethod.invoke(mc);
        } catch (Throwable ignored) {
        }
    }

    // ---- IPlayerControllerMP ----

    public static void invokeSyncCurrentPlayItem(Object controller) {
        if (!(controller instanceof PlayerControllerMP)) {
            return;
        }
        try {
            if (syncPlayItemMethod == null) {
                syncPlayItemMethod = method(PlayerControllerMP.class,
                        "func_78750_j", "syncCurrentPlayItem");
            }
            syncPlayItemMethod.invoke(controller);
        } catch (Throwable ignored) {
        }
    }

    // ---- IEntityPlayerSP ----

    public static boolean getServerSprintState(Object player) {
        return getBoolean(player, sprintStateField, "field_175171_bO", "serverSprintState");
    }

    public static void setServerSprintState(Object player, boolean value) {
        setBoolean(player, sprintStateField, "field_175171_bO", "serverSprintState", value);
    }

    public static boolean getServerSneakState(Object player) {
        return getBoolean(player, sneakStateField, "field_175170_bN", "serverSneakState");
    }

    public static void setServerSneakState(Object player, boolean value) {
        setBoolean(player, sneakStateField, "field_175170_bN", "serverSneakState", value);
    }

    public static double getLastReportedPosX(Object player) {
        return getDouble(player, lastPosXField, "field_175172_bI", "lastReportedPosX");
    }

    public static void setLastReportedPosX(Object player, double value) {
        setDouble(player, lastPosXField, "field_175172_bI", "lastReportedPosX", value);
    }

    public static double getLastReportedPosY(Object player) {
        return getDouble(player, lastPosYField, "field_175166_bJ", "lastReportedPosY");
    }

    public static void setLastReportedPosY(Object player, double value) {
        setDouble(player, lastPosYField, "field_175166_bJ", "lastReportedPosY", value);
    }

    public static double getLastReportedPosZ(Object player) {
        return getDouble(player, lastPosZField, "field_175167_bK", "lastReportedPosZ");
    }

    public static void setLastReportedPosZ(Object player, double value) {
        setDouble(player, lastPosZField, "field_175167_bK", "lastReportedPosZ", value);
    }

    public static float getLastReportedYaw(Object player) {
        return getFloat(player, lastYawField, "field_175164_bL", "lastReportedYaw");
    }

    public static void setLastReportedYaw(Object player, float value) {
        setFloat(player, lastYawField, "field_175164_bL", "lastReportedYaw", value);
    }

    public static float getLastReportedPitch(Object player) {
        return getFloat(player, lastPitchField, "field_175165_bM", "lastReportedPitch");
    }

    public static void setLastReportedPitch(Object player, float value) {
        setFloat(player, lastPitchField, "field_175165_bM", "lastReportedPitch", value);
    }

    public static int getPositionUpdateTicks(Object player) {
        return getInt(player, positionTicksField, "field_175168_bP", "positionUpdateTicks");
    }

    public static void setPositionUpdateTicks(Object player, int value) {
        setInt(player, positionTicksField, "field_175168_bP", "positionUpdateTicks", value);
    }

    public static void setSprintToggleTimer(Object player, int value) {
        setInt(player, sprintToggleField, "field_71156_d", "sprintToggleTimer", value);
    }

    // ---- reflection helpers ----

    private static boolean getBoolean(Object target, Field cached, String srg, String mcp) {
        if (target == null) {
            return false;
        }
        try {
            Field field = cached != null ? cached : accessible(EntityPlayerSP.class, srg, mcp);
            if (srg.equals("field_175171_bO")) {
                sprintStateField = field;
            } else if (srg.equals("field_175170_bN")) {
                sneakStateField = field;
            }
            return field.getBoolean(target);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void setBoolean(Object target, Field cached, String srg, String mcp, boolean value) {
        if (target == null) {
            return;
        }
        try {
            Field field = cached != null ? cached : accessible(EntityPlayerSP.class, srg, mcp);
            if (srg.equals("field_175171_bO")) {
                sprintStateField = field;
            } else if (srg.equals("field_175170_bN")) {
                sneakStateField = field;
            }
            field.setBoolean(target, value);
        } catch (Throwable ignored) {
        }
    }

    private static double getDouble(Object target, Field cached, String srg, String mcp) {
        if (target == null) {
            return 0.0D;
        }
        try {
            Field field = cached != null ? cached : accessible(EntityPlayerSP.class, srg, mcp);
            if (srg.equals("field_175172_bI")) {
                lastPosXField = field;
            } else if (srg.equals("field_175166_bJ")) {
                lastPosYField = field;
            } else if (srg.equals("field_175167_bK")) {
                lastPosZField = field;
            }
            return field.getDouble(target);
        } catch (Throwable t) {
            return 0.0D;
        }
    }

    private static void setDouble(Object target, Field cached, String srg, String mcp, double value) {
        if (target == null) {
            return;
        }
        try {
            Field field = cached != null ? cached : accessible(EntityPlayerSP.class, srg, mcp);
            if (srg.equals("field_175172_bI")) {
                lastPosXField = field;
            } else if (srg.equals("field_175166_bJ")) {
                lastPosYField = field;
            } else if (srg.equals("field_175167_bK")) {
                lastPosZField = field;
            }
            field.setDouble(target, value);
        } catch (Throwable ignored) {
        }
    }

    private static float getFloat(Object target, Field cached, String srg, String mcp) {
        if (target == null) {
            return 0.0F;
        }
        try {
            Field field = cached != null ? cached : accessible(EntityPlayerSP.class, srg, mcp);
            if (srg.equals("field_175164_bL")) {
                lastYawField = field;
            } else if (srg.equals("field_175165_bM")) {
                lastPitchField = field;
            }
            return field.getFloat(target);
        } catch (Throwable t) {
            return 0.0F;
        }
    }

    private static void setFloat(Object target, Field cached, String srg, String mcp, float value) {
        if (target == null) {
            return;
        }
        try {
            Field field = cached != null ? cached : accessible(EntityPlayerSP.class, srg, mcp);
            if (srg.equals("field_175164_bL")) {
                lastYawField = field;
            } else if (srg.equals("field_175165_bM")) {
                lastPitchField = field;
            }
            field.setFloat(target, value);
        } catch (Throwable ignored) {
        }
    }

    private static int getInt(Object target, Field cached, String srg, String mcp) {
        if (target == null) {
            return 0;
        }
        try {
            Field field = cached != null ? cached : accessible(EntityPlayerSP.class, srg, mcp);
            if (srg.equals("field_175168_bP")) {
                positionTicksField = field;
            }
            return field.getInt(target);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void setInt(Object target, Field cached, String srg, String mcp, int value) {
        if (target == null) {
            return;
        }
        try {
            Field field = cached != null ? cached : accessible(EntityPlayerSP.class, srg, mcp);
            if (srg.equals("field_175168_bP")) {
                positionTicksField = field;
            } else if (srg.equals("field_71156_d")) {
                sprintToggleField = field;
            }
            field.setInt(target, value);
        } catch (Throwable ignored) {
        }
    }

    private static Field accessible(Class<?> owner, String srg, String mcp) throws Exception {
        Field field;
        try {
            field = owner.getDeclaredField(srg);
        } catch (NoSuchFieldException e) {
            field = owner.getDeclaredField(mcp);
        }
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> owner, String srg, String mcp) throws Exception {
        Method m;
        try {
            m = owner.getDeclaredMethod(srg);
        } catch (NoSuchMethodException e) {
            m = owner.getDeclaredMethod(mcp);
        }
        m.setAccessible(true);
        return m;
    }
}
