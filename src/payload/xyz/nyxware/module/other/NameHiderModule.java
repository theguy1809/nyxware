package xyz.nyxware.module.other;

import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;

/**
 * Name Hider. The actual replacing is done in Hooks.renderString using the name
 * from ChatCommands (.cname). This class only makes the module exist so the
 * ClickGUI entry works and Hooks finds an enabled module.
 */
public class NameHiderModule extends Module {
    public NameHiderModule(int key) {
        super("Name Hider", Category.other, key);
        this.lite = true;
    }
}
