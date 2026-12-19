package xyz.nyxware.inject;

/**
 * Tiny bridge between the injected Java payload and NyxwarePayload.dll.
 *
 * The DLL calls RegisterNatives() on this class after it has been defined in
 * LaunchClassLoader.  selfDestruct() calls signalUnload(), which flips the
 * native event the worker thread is waiting on.  When running the payload in a
 * plain JVM (for development tests) the native calls fail with
 * UnsatisfiedLinkError and are deliberately ignored.
 */
public final class NativeBridge {
    private NativeBridge() {
    }

    /** Set by the native DLL when it has installed its native methods. */
    public static native void signalUnload();

    /** Returns true while NyxwarePayload.dll is resident. */
    public static native boolean isLoaded();

    public static boolean available() {
        try {
            return isLoaded();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void requestUnload() {
        try {
            signalUnload();
        } catch (Throwable ignored) {
            // Standalone/development mode: no native DLL attached.
        }
    }
}
