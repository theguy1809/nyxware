package xyz.nyxware.module.player;

import xyz.nyxware.client.Clutch;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;

/**
 * Clutch module entry. The behaviour is the reference source Clutch port in
 * xyz.nyxware.client.Clutch; this class lets the rotation manager ask for the
 * silent aim rotation and exposes the block count info.
 */
public class ClutchModule extends Module {
    public ClutchModule(int key) {
        super("Clutch", Category.player, key);
        this.lite = false;
    }

    @Override
    public void onEnable() {
        Clutch.reset();
    }

    @Override
    public void onDisable() {
        Clutch.reset();
    }

    @Override
    public float[] getRotations(float yaw, float pitch) {
        return Clutch.getRotations(yaw, pitch);
    }

    @Override
    public String getInfo() {
        String info = Clutch.getInfo();
        return info == null ? "" : info;
    }
}
