package xyz.nyxware.module.movement;

import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.MovementInputFromOptions;
import xyz.nyxware.client.TickDriver;

/**
 * Movement input used when the player Mixin is missing.  It runs the silent
 * rotation move fix right after updatePlayerMoveState(), when the walking
 * hook's MixinMovementInputFromOptions would normally run.
 */
public final class FallbackMovementInput extends MovementInputFromOptions {
    public FallbackMovementInput(GameSettings settings) {
        super(settings);
    }

    @Override
    public void func_78898_a() {
        super.func_78898_a();
        TickDriver.fixMovementInput(this);
    }
}
