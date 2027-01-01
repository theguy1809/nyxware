package xyz.nyxware.inject;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

/**
 * Memory-only entry point for the nyxware client.
 *
 * The native loader defines all payload classes through LaunchClassLoader and
 * then calls init().  init() hops onto the Minecraft main thread, installs the
 * in-memory asset URL handler, walks the client's normal startup sequence and
 * registers every listener on the Forge/FML bus.  selfDestruct() performs the
 * inverse and finally tells NyxwarePayload.dll that it may unload.
 */
public final class ClientBootstrap {
    private static final Object LOCK = new Object();
    private static final String PREFIX = "[NyxwareNative] ";

    private static volatile boolean initialized;
    private static volatile boolean shutdownStarted;
    private static volatile boolean retryStarted;
    private static volatile boolean storageConfigured;
    private static volatile boolean memoryOnly;
    private static volatile Thread mcThread;
    private static volatile ClassLoader payloadLoader;

    private static Object clickGuiMod;
    private static Object renderDispatcher;
    private static Object keystrokes;
    private static Object keystrokesInstance;
    private static ClientBootstrap keyListener;
    private static boolean selfDestructKeyHeld;
    private static Field hurtTimeField;
    private static Method hurtCamMethod;
    private static Object hurtCamSavedPlayer;
    private static int hurtCamSavedTime;
    private static volatile Class<?> checkedPlayerClass;
    private static volatile boolean playerMixinPresent;
    private static volatile Method hooksOnUpdate;
    private static Method fallbackRestoreMethod;
    private static Method fallbackRotationMethod;
    private static Method fallbackInputMethod;
    private static boolean preUpdateFallbackLogged;

    private ClientBootstrap() {
    }

    public static boolean isInitialized() {
        return initialized;
    }

    /**
     * Emergency unload keybind.  Hold right shift and press End; the handler
     * runs on the client thread, so selfDestruct() can clean up immediately.
     */
    @SubscribeEvent
    public void onKeyInput(InputEvent.KeyInputEvent event) {
        try {
            if (!Keyboard.getEventKeyState()) {
                selfDestructKeyHeld = false;
                return;
            }
            if (Keyboard.getEventKey() == Keyboard.KEY_END
                    && Keyboard.isKeyDown(Keyboard.KEY_RSHIFT)) {
                if (!selfDestructKeyHeld) {
                    selfDestructKeyHeld = true;
                    log("self-destruct keybind pressed");
                    selfDestruct();
                }
            }
        } catch (Throwable ignored) {
            // Never let an input edge case break the game loop.
        }
    }

    /**
     * Called by the native DLL from its attach worker.  The actual setup is
     * always scheduled through Minecraft.addScheduledTask so no GUI, renderer
     * or event-listener state is touched off the game thread.
     */
    public static void init() {
        if (shutdownStarted) {
            /* The DLL can be injected again after a completed self-destruct;
             * the payload classes stay defined in LaunchClassLoader, so reset
             * the latch and initialize a fresh session. */
            synchronized (LOCK) {
                if (shutdownStarted) {
                    shutdownStarted = false;
                    retryStarted = false;
                    initialized = false;
                }
            }
        }
        try {
            payloadLoader = ClientBootstrap.class.getClassLoader();
            if (!gameClassLoaded("net.minecraft.client.Minecraft")) {
                startInitRetry();
                return;
            }
            final Minecraft mc = Minecraft.getMinecraft();
            if (mc == null) {
                startInitRetry();
                return;
            }
            mcThread = Thread.currentThread();
            mc.addScheduledTask(new Runnable() {
                @Override
                public void run() {
                    initializeOnMainThread();
                }
            });
        } catch (Throwable t) {
            logError("init scheduling failed", t);
        }
    }

    private static void startInitRetry() {
        if (retryStarted) {
            return;
        }
        retryStarted = true;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 240 && !shutdownStarted; i++) {
                    try {
                        if (gameClassLoaded("net.minecraft.client.Minecraft")
                                && Minecraft.getMinecraft() != null) {
                            init();
                            return;
                        }
                        Thread.sleep(500L);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    } catch (Throwable t) {
                        logError("init retry failed", t);
                        return;
                    }
                }
                logError("Minecraft instance never became available", null);
            }
        }, "NyxwareNative-Init");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * True when the game classloader has already loaded this class.  Avoids
     * touching Minecraft classes before the game itself does (the smoke JVM
     * has no Minecraft instance).
     */
    private static boolean gameClassLoaded(String name) {
        try {
            Class<?> launchClass = Class.forName("net.minecraft.launchwrapper.Launch", true,
                    ClientBootstrap.class.getClassLoader());
            Object loaderObj = launchClass.getField("classLoader").get(null);
            if (loaderObj == null) {
                return false;
            }
            Field cachedField = loaderObj.getClass().getDeclaredField("cachedClasses");
            cachedField.setAccessible(true);
            java.util.Map<?, ?> cached = (java.util.Map<?, ?>) cachedField.get(loaderObj);
            return cached != null && cached.containsKey(name);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void initializeOnMainThread() {
        synchronized (LOCK) {
            if (initialized || shutdownStarted) {
                return;
            }
            try {
                mcThread = Thread.currentThread();
                log("initializing on thread " + Thread.currentThread().getName());

                MemoryResources.install();

                step("Mixin bootstrap", new Task() {
                    @Override
                    public void run() throws Throwable {
                        bootstrapRuntimeMixins();
                    }
                });
                // Configure storage only after Mixin is ready, so no payload
                // class is defined before the Mixin transformer is active.
                configureStorage();
                step("ModuleManager.init", new Task() {
                    @Override
                    public void run() throws Throwable {
                        callStatic(cls("xyz.nyxware.module.ModuleManager"), "init", new Class<?>[0]);
                    }
                });
                step("Linker.linkAll", new Task() {
                    @Override
                    public void run() throws Throwable {
                        callStatic(cls("xyz.nyxware.hook.Linker"), "linkAll", new Class<?>[0]);
                    }
                });
                step("script runtime", new Task() {
                    @Override
                    public void run() throws Throwable {
                        callStatic(cls("xyz.nyxware.script.ScriptReflection"), "init", new Class<?>[0]);
                        Class<?> delegated = cls("xyz.nyxware.script.ScriptDelegated");
                        Class<?> events = cls("xyz.nyxware.script.ScriptEvents");
                        events.getMethod("bind", Class.class).invoke(null, delegated);
                    }
                });
                step("ClickGui construction", new Task() {
                    @Override
                    public void run() throws Throwable {
                        Class<?> guiClass = cls("xyz.nyxware.gui.ClickGui");
                        Object gui = guiClass.getConstructor().newInstance();
                        setStatic(guiClass, "instance", gui);
                    }
                });
                step("ClientConfig.load", new Task() {
                    @Override
                    public void run() throws Throwable {
                        if (memoryOnly) {
                            log("memory-only storage: initial config load skipped");
                            return;
                        }
                        callStatic(cls("xyz.nyxware.client.ClientConfig"), "load", new Class<?>[0]);
                    }
                });

                step("ClickGuiMod listener", new Task() {
                    @Override
                    public void run() throws Throwable {
                        Class<?> type = cls("xyz.nyxware.ClickGuiMod");
                        clickGuiMod = type.getConstructor().newInstance();
                        register(clickGuiMod);
                    }
                });
                step("RenderDispatcher listener", new Task() {
                    @Override
                    public void run() throws Throwable {
                        Class<?> type = cls("xyz.nyxware.client.RenderDispatcher");
                        renderDispatcher = type.getConstructor().newInstance();
                        register(renderDispatcher);
                    }
                });
                step("Keystrokes listener", new Task() {
                    @Override
                    public void run() throws Throwable {
                        Class<?> type = cls("xyz.nyxware.client.Keystrokes");
                        keystrokes = type.getConstructor().newInstance();
                        register(keystrokes);
                        keystrokesInstance = type.getConstructor().newInstance();
                        setStatic(type, "instance", keystrokesInstance);
                        callStatic(type, "load", new Class<?>[0]);
                    }
                });
                step("self-destruct keybind", new Task() {
                    @Override
                    public void run() throws Throwable {
                        keyListener = new ClientBootstrap();
                        register(keyListener);
                    }
                });
                step("keystrokes command", new Task() {
                    @Override
                    public void run() throws Throwable {
                        registerKeystrokesCommand();
                    }
                });
                step("LegitSilentAura.register", new Task() {
                    @Override
                    public void run() throws Throwable {
                        callStatic(cls("xyz.nyxware.silentaura.LegitSilentAura"), "register", new Class<?>[0]);
                    }
                });

                initialized = true;
                log("initialized; modules=" + moduleCount());
            } catch (Throwable t) {
                logError("main-thread initialization failed", t);
            }
        }
    }

    /**
     * Disables modules, removes every listener that belongs to the injected
     * class loader, clears static roots, then releases the native DLL.
     */
    public static void selfDestruct() {
        if (shutdownStarted) {
            return;
        }
        shutdownStarted = true;
        try {
            final Minecraft mc = Minecraft.getMinecraft();
            if (mc == null) {
                shutdownOnMainThread();
                return;
            }
            if (mcThread == Thread.currentThread()) {
                shutdownOnMainThread();
            } else {
                mc.addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        shutdownOnMainThread();
                    }
                });
            }
        } catch (Throwable t) {
            logError("self-destruct scheduling failed", t);
            shutdownOnMainThread();
        }
    }

    private static void shutdownOnMainThread() {
        synchronized (LOCK) {
            try {
                log("self-destruct requested");
                restoreHurtCam();
                disableAllModules();
                unbindHotkeys();
                closePayloadScreens();
                unregisterPayloadListeners();
                saveConfig();
                clearStaticReferences();
                initialized = false;
                log("self-destruct complete; signalling native unload");
            } catch (Throwable t) {
                logError("self-destruct cleanup failed", t);
            } finally {
                NativeBridge.requestUnload();
            }
        }
    }

    /**
     * Boots the bundled SpongePowered Mixin runtime after injection.  The
     * Mixin transformer is registered on LaunchClassLoader, so every game
     * class loaded after this point (EntityPlayerSP, NetworkManager, the
     * movement classes, ...) gets the normal client hooks.  Classes that were
     * already loaded before injection cannot be transformed; injecting at the
     * main menu before joining a world covers all gameplay hooks.
     */
    private static void bootstrapRuntimeMixins() throws Throwable {
        boolean booted = false;
        MemoryResources.prepareMixinAccess();
        // The Mixin runtime is defined in the game classloader (the loader of
        // Launch and LaunchClassLoader), the same loader LaunchClassLoader
        // delegates excluded org.spongepowered.asm.* packages to.
        Class<?> launchClass = Class.forName("net.minecraft.launchwrapper.Launch", true, payloadLoader);
        ClassLoader mixinLoader = launchClass.getClassLoader();
        if (mixinLoader == null) {
            mixinLoader = ClassLoader.getSystemClassLoader();
        }
        try {
            Class<?> boot = Class.forName("org.spongepowered.asm.launch.MixinBootstrap", true, mixinLoader);
            boot.getMethod("init").invoke(null);
            booted = true;
        } catch (Throwable t) {
            logError("MixinBootstrap.init failed", t);
        }
        Class<?> envClass = Class.forName("org.spongepowered.asm.mixin.MixinEnvironment", true, mixinLoader);
        Class<?> sideClass = Class.forName("org.spongepowered.asm.mixin.MixinEnvironment$Side", true, mixinLoader);
        Object env = envClass.getMethod("getDefaultEnvironment").invoke(null);
        Object clientSide = enumConstant(sideClass, "CLIENT");
        envClass.getMethod("setSide", sideClass).invoke(env, clientSide);
        Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", true, mixinLoader);
        mixins.getMethod("addConfiguration", String.class)
                .invoke(null, "clickgui.mixins.json");
        Class<?> phaseClass = Class.forName("org.spongepowered.asm.mixin.MixinEnvironment$Phase", true, mixinLoader);
        Method gotoPhase = envClass.getDeclaredMethod("gotoPhase", phaseClass);
        gotoPhase.setAccessible(true);
        Object defaultPhase = phaseClass.getField("DEFAULT").get(null);
        gotoPhase.invoke(null, defaultPhase);
        boolean playerLoaded = false;
        try {
            Object loaderObj = launchClass.getField("classLoader").get(null);
            if (loaderObj != null) {
                Field cachedField = loaderObj.getClass().getDeclaredField("cachedClasses");
                cachedField.setAccessible(true);
                java.util.Map<?, ?> cached = (java.util.Map<?, ?>) cachedField.get(loaderObj);
                playerLoaded = cached != null && cached.containsKey(
                        "net.minecraft.client.entity.EntityPlayerSP");
            }
        } catch (Throwable ignored) {
            // The advisory log must never stop the bootstrap.
        }
        log("Mixin runtime ready (booted=" + booted + ", player=" +
                (playerLoaded ? "already loaded; restart and inject at main menu" : "will be transformed on join") + ")");
        if (!booted) {
            throw new IllegalStateException("Mixin bootstrap did not complete");
        }
    }

    /**
     * Sprint, Scaffold, KillAura and the other pre-update modules are driven
     * by Hooks.onUpdate(), which MixinEntityPlayerSP injects into
     * EntityPlayerSP.onUpdate().  If EntityPlayerSP was already loaded when
     * the client was injected, that Mixin is skipped.  This Forge tick event
     * runs on the same path (before onLivingUpdate) and calls the hook only
     * when the Mixin handler is missing from the player class.
     */
    @SubscribeEvent
    public void onPlayerTick(TickEvent.PlayerTickEvent event) {
        try {
            if (event.phase != TickEvent.Phase.START) {
                return;
            }
            if (!initialized || shutdownStarted) {
                return;
            }
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null || event.player == null
                    || (Object) event.player != (Object) mc.thePlayer) {
                return;
            }
            if (playerMixinPresent(event.player.getClass())) {
                return;
            }
            Method hook = hooksOnUpdate;
            if (hook == null) {
                hook = cls("xyz.nyxware.hook.Hooks").getMethod("onUpdate");
                hooksOnUpdate = hook;
            }
            if (!preUpdateFallbackLogged) {
                preUpdateFallbackLogged = true;
                log("EntityPlayerSP Mixin missing; pre-update hook runs from PlayerTickEvent");
            }
            invokeFallback(fallbackRestoreMethod, "restoreFallbackRotation", 1);
            hook.invoke(null);
            invokeFallback(fallbackRotationMethod, "applyFallbackRotation", 2);
            invokeFallback(fallbackInputMethod, "installFallbackMovementInput", 3);
        } catch (Throwable ignored) {
            // Never break the player tick.
        }
    }

    /** Calls a TickDriver fallback method after the tick event registered it. */
    private static void invokeFallback(Method cached, String name, int slot) throws Throwable {
        Method method = cached;
        if (method == null) {
            method = cls("xyz.nyxware.client.TickDriver").getMethod(name);
            if (slot == 1) {
                fallbackRestoreMethod = method;
            } else if (slot == 2) {
                fallbackRotationMethod = method;
            } else {
                fallbackInputMethod = method;
            }
        }
        method.invoke(null);
    }

    private static boolean playerMixinPresent(Class<?> playerClass) {
        if (checkedPlayerClass == playerClass) {
            return playerMixinPresent;
        }
        boolean found = false;
        try {
            for (Method method : playerClass.getDeclaredMethods()) {
                if (method.getName().startsWith("handler$clickgui$onUpdate")) {
                    found = true;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        playerMixinPresent = found;
        checkedPlayerClass = playerClass;
        return found;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object enumConstant(Class<?> enumClass, String name) {
        return Enum.valueOf((Class) enumClass, name);
    }

    /**
     * NoHurtCam fallback for EntityRenderer, which is already loaded when the
     * client is injected and therefore cannot receive its Mixin.  Hiding the
     * local player's hurtTime while a frame is rendered removes the camera
     * wobble (and damage tint); the value is restored right after the frame.
     */
    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        try {
            if (event.phase == TickEvent.Phase.START) {
                restoreHurtCam();
                if (!noHurtCamActive()) {
                    return;
                }
                Minecraft mc = Minecraft.getMinecraft();
                if (mc == null || mc.thePlayer == null) {
                    return;
                }
                Field field = hurtTimeField(mc.thePlayer);
                if (field == null) {
                    return;
                }
                int hurt = field.getInt(mc.thePlayer);
                if (hurt > 0) {
                    hurtCamSavedPlayer = mc.thePlayer;
                    hurtCamSavedTime = hurt;
                    field.setInt(mc.thePlayer, 0);
                }
            } else {
                restoreHurtCam();
            }
        } catch (Throwable ignored) {
            // Never break the render loop.
        }
    }

    private static boolean noHurtCamActive() {
        try {
            if (hurtCamMethod == null) {
                Class<?> camera = cls("xyz.nyxware.module.render.CameraModules");
                hurtCamMethod = camera.getMethod("hurtCam");
            }
            Object value = hurtCamMethod.invoke(null);
            return value instanceof Float && ((Float) value).floatValue() != 14.0f;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Field hurtTimeField(Object player) {
        if (hurtTimeField == null) {
            Class<?> type = player.getClass();
            while (type != null && hurtTimeField == null) {
                try {
                    Field field = type.getDeclaredField("field_70737_aN");
                    field.setAccessible(true);
                    hurtTimeField = field;
                } catch (NoSuchFieldException e) {
                    type = type.getSuperclass();
                }
            }
        }
        return hurtTimeField;
    }

    private static void restoreHurtCam() {
        if (hurtCamSavedPlayer == null) {
            return;
        }
        try {
            Field field = hurtTimeField(hurtCamSavedPlayer);
            if (field != null) {
                field.setInt(hurtCamSavedPlayer, hurtCamSavedTime);
            }
        } catch (Throwable ignored) {
        }
        hurtCamSavedPlayer = null;
        hurtCamSavedTime = 0;
    }

    private static void register(Object listener) {
        if (listener == null) {
            return;
        }
        MinecraftForge.EVENT_BUS.register(listener);
        // In Forge 1.8.9 this is the same bus instance, but registering on
        // both is harmless (EventBus.register is idempotent) and documents the
        // intended dual-bus behaviour.
        try {
            FMLCommonHandler.instance().bus().register(listener);
        } catch (Throwable t) {
            logError("FML bus register failed for " + listener.getClass().getName(), t);
        }
    }

    private static void registerKeystrokesCommand() throws Throwable {
        Class<?> handlerClass = Class.forName("net.minecraftforge.client.ClientCommandHandler",
                true, payloadLoader);
        Object handler = handlerClass.getField("instance").get(null);
        if (handler == null) {
            log("ClientCommandHandler.instance is null; command not registered");
            return;
        }
        Object command = cls("xyz.nyxware.client.KeystrokesGui$Command").getConstructor().newInstance();
        Class<?> commandInterface = Class.forName("net.minecraft.command.ICommand", true, payloadLoader);
        Method register = handlerClass.getMethod("func_71560_a", commandInterface);
        register.invoke(handler, command);
    }

    private static void disableAllModules() {
        try {
            Class<?> manager = cls("xyz.nyxware.module.ModuleManager");
            Object value = manager.getField("modules").get(null);
            if (!(value instanceof List)) {
                return;
            }
            List<?> modules = (List<?>) value;
            Object[] copy = modules.toArray();
            for (Object module : copy) {
                if (module == null) {
                    continue;
                }
                try {
                    Method isEnabled = module.getClass().getMethod("isEnabled");
                    if (Boolean.TRUE.equals(isEnabled.invoke(module))) {
                        module.getClass().getMethod("disable").invoke(module);
                    }
                } catch (Throwable t) {
                    logError("failed to disable " + module.getClass().getName(), t);
                }
            }
            log("disabled " + copy.length + " modules");
        } catch (Throwable t) {
            logError("module disable sweep failed", t);
        }
    }

    private static void unbindHotkeys() {
        try {
            Class<?> manager = cls("xyz.nyxware.module.ModuleManager");
            Object value = manager.getField("modules").get(null);
            if (value instanceof List) {
                for (Object module : new ArrayList<Object>((List<?>) value)) {
                    if (module == null) {
                        continue;
                    }
                    try {
                        Field keycode = module.getClass().getField("keycode");
                        keycode.setInt(module, 0);
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (clickGuiMod != null) {
                try {
                    Field held = clickGuiMod.getClass().getDeclaredField("held");
                    held.setAccessible(true);
                    Object map = held.get(clickGuiMod);
                    if (map instanceof Map) {
                        ((Map<?, ?>) map).clear();
                    }
                } catch (Throwable ignored) {
                }
            }
            log("module hotkeys unbound");
        } catch (Throwable t) {
            logError("hotkey unbind failed", t);
        }
    }

    private static void closePayloadScreens() {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc == null) {
                return;
            }
            GuiScreen screen = mc.currentScreen;
            if (screen != null && screen.getClass().getClassLoader() == payloadLoader) {
                mc.displayGuiScreen(null);
                log("closed payload GUI: " + screen.getClass().getName());
            }
        } catch (Throwable t) {
            logError("screen close failed", t);
        }
    }

    private static void unregisterPayloadListeners() {
        unregisterFrom(MinecraftForge.EVENT_BUS);
        try {
            unregisterFrom(FMLCommonHandler.instance().bus());
        } catch (Throwable t) {
            logError("FML bus unregister failed", t);
        }
    }

    private static void unregisterFrom(EventBus bus) {
        if (bus == null) {
            return;
        }
        try {
            Field listenersField = EventBus.class.getDeclaredField("listeners");
            listenersField.setAccessible(true);
            Object value = listenersField.get(bus);
            if (!(value instanceof Map)) {
                return;
            }
            Object[] keys = ((Map<?, ?>) value).keySet().toArray();
            int removed = 0;
            for (Object listener : keys) {
                if (listener == null || listener.getClass().getClassLoader() != payloadLoader) {
                    continue;
                }
                try {
                    bus.unregister(listener);
                    removed++;
                } catch (Throwable t) {
                    logError("bus.unregister failed for " + listener.getClass().getName(), t);
                }
            }
            log("unregistered " + removed + " payload listeners from bus " + bus);
        } catch (Throwable t) {
            logError("listener sweep failed", t);
        }
    }

    private static void saveConfig() {
        if (memoryOnly) {
            return;
        }
        try {
            callStatic(cls("xyz.nyxware.client.ClientConfig"), "save", new Class<?>[0]);
        } catch (Throwable t) {
            logError("config save failed", t);
        }
    }

    private static void clearStaticReferences() {
        try {
            Class<?> manager = cls("xyz.nyxware.module.ModuleManager");
            clearCollection(manager, "modules");
            clearCollection(manager, "enabledModules");
            clearCollection(manager, "afterDisableQueue");
            clearCollection(manager, "closet");
            clearCollection(manager, "hudOrder");
            clearCollection(manager, "linked");
            clearCollection(manager, "categories");
            clearCollection(manager, "byName");
            clearCollection(manager, "byLowerName");
            setStaticIfPresent(manager, "gui", null);
            setStaticIfPresent(manager, "commandLine", null);
            setStaticIfPresent(manager, "chatCommands", null);
            setStaticIfPresent(manager, "irc", null);
            setStaticIfPresent(manager, "settings", null);
            setStaticIfPresent(manager, "assistant", null);
            setStaticIfPresent(manager, "hud", null);

            setStaticIfPresent(cls("xyz.nyxware.gui.ClickGui"), "instance", null);
            setStaticIfPresent(cls("xyz.nyxware.client.Keystrokes"), "instance", null);
            setStaticIfPresent(cls("xyz.nyxware.client.KeystrokesGui"), "open", Boolean.FALSE);
            setStaticIfPresent(cls("xyz.nyxware.client.ClientConfig"), "defaultProfile", null);
            setStaticIfPresent(cls("xyz.nyxware.silentaura.LegitSilentAura"), "INSTANCE", null);

            clickGuiMod = null;
            renderDispatcher = null;
            keystrokes = null;
            keystrokesInstance = null;
            keyListener = null;
            selfDestructKeyHeld = false;
            hurtTimeField = null;
            hurtCamMethod = null;
            hurtCamSavedPlayer = null;
            hurtCamSavedTime = 0;
            checkedPlayerClass = null;
            playerMixinPresent = false;
            hooksOnUpdate = null;
            fallbackRestoreMethod = null;
            fallbackRotationMethod = null;
            fallbackInputMethod = null;
            preUpdateFallbackLogged = false;
            log("static references cleared");
        } catch (Throwable t) {
            logError("static reference cleanup failed", t);
        }
        System.gc();
    }

    private static void clearCollection(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            Object value = field.get(null);
            if (value instanceof Map) {
                ((Map<?, ?>) value).clear();
            } else if (value instanceof List) {
                ((List<?>) value).clear();
            } else if (value instanceof java.util.Collection) {
                ((java.util.Collection<?>) value).clear();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void setStaticIfPresent(Class<?> owner, String name, Object value) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (Throwable ignored) {
        }
    }

    private static void configureStorage() {
        if (storageConfigured) {
            return;
        }
        try {
            Class<?> config = cls("xyz.nyxware.client.ClientConfig");
            String mode = System.getProperty("nyxware.storage", "appdata").toLowerCase(Locale.ROOT);
            if ("memory".equals(mode)) {
                memoryOnly = true;
                storageConfigured = true;
                log("config storage: memory-only");
                return;
            }
            if (!"appdata".equals(mode) && !"minecraft".equals(mode)) {
                mode = "appdata";
            }
            if ("minecraft".equals(mode)) {
                storageConfigured = true;
                log("config storage: default .minecraft/keystrokes");
                return;
            }
            String base = System.getenv("APPDATA");
            if (base == null || base.trim().isEmpty()) {
                base = System.getProperty("user.home");
            }
            File dir = new File(base, "nyxware" + File.separator + "keystrokes");
            if (!dir.exists() && !dir.mkdirs()) {
                log("could not create config directory " + dir.getAbsolutePath());
            }
            Field field = config.getDeclaredField("DIR");
            field.setAccessible(true);
            field.set(null, dir.getAbsolutePath());
            storageConfigured = true;
            log("config storage: " + dir.getAbsolutePath());
        } catch (Throwable t) {
            storageConfigured = true;
            logError("config storage setup failed", t);
        }
    }

    private static int moduleCount() {
        try {
            Class<?> manager = cls("xyz.nyxware.module.ModuleManager");
            Object value = manager.getField("modules").get(null);
            return value instanceof List ? ((List<?>) value).size() : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static Class<?> cls(String name) throws ClassNotFoundException {
        return Class.forName(name, true, payloadLoader);
    }

    private static Object callStatic(Class<?> owner, String name, Class<?>[] types, Object... args)
            throws Throwable {
        Method method = owner.getMethod(name, types);
        return method.invoke(null, args);
    }

    private static void setStatic(Class<?> owner, String name, Object value) throws Throwable {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    private static void step(String label, Task task) {
        try {
            task.run();
            log("ok: " + label);
        } catch (Throwable t) {
            logError("failed: " + label, t);
        }
    }

    private static void log(String message) {
        System.out.println(PREFIX + message);
    }

    private static void logError(String message, Throwable t) {
        System.err.println(PREFIX + message);
        if (t != null) {
            t.printStackTrace(System.err);
        }
    }

    private interface Task {
        void run() throws Throwable;
    }
}
