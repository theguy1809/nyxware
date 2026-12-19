package net.minecraft.launchwrapper;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Test harness only.  This class shadows launchwrapper's real Launch so the
 * native loader can attach to an ordinary JVM with a Launch.classLoader
 * field, exactly like a Forge 1.8.9 client.
 *
 * The launch classpath is fed to LaunchClassLoader as URL sources, mirroring
 * how real launchwrapper loads the game and its libraries.
 */
public final class Launch {
    public static LaunchClassLoader classLoader;

    public static void main(String[] args) throws Exception {
        List<URL> urls = new ArrayList<URL>();
        for (String entry : System.getProperty("java.class.path").split(
                File.pathSeparator)) {
            if (entry.length() != 0) {
                urls.add(new File(entry).toURI().toURL());
            }
        }
        classLoader = new LaunchClassLoader(urls.toArray(new URL[urls.size()]));
        System.out.println("[smoke] classLoader=" + classLoader);
        System.out.flush();

        Class<?> bootstrap = null;
        for (int attempt = 0; attempt < 240; attempt++) {
            try {
                bootstrap = Class.forName("xyz.nyxware.inject.ClientBootstrap",
                        true, classLoader);
                break;
            } catch (ClassNotFoundException e) {
                Thread.sleep(250L);
            }
        }
        if (bootstrap == null) {
            System.out.println("[smoke] payload never appeared");
            System.exit(2);
        }
        System.out.println("[smoke] payload defined: " + bootstrap.getName());

        // MemoryResources is defined later than ClientBootstrap; wait for it
        // so the harness never asks for a class the loader has not reached.
        Class<?> resources = null;
        for (int attempt = 0; attempt < 240; attempt++) {
            try {
                resources = Class.forName("xyz.nyxware.inject.MemoryResources",
                        true, classLoader);
                break;
            } catch (ClassNotFoundException e) {
                Thread.sleep(250L);
            }
        }
        if (resources == null) {
            System.out.println("[smoke] MemoryResources never appeared");
            System.exit(2);
        }
        resources.getMethod("install").invoke(null);
        java.io.InputStream asset = classLoader.getResourceAsStream(
                "assets/clickgui/modules.json");
        int assetBytes = 0;
        if (asset != null) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = asset.read(buffer)) > 0) {
                assetBytes += read;
            }
            asset.close();
        }
        System.out.println("[smoke] asset modules.json bytes=" + assetBytes);

        Method isInitialized = bootstrap.getMethod("isInitialized");
        boolean initialized = false;
        for (int attempt = 0; attempt < 40; attempt++) {
            initialized = Boolean.TRUE.equals(isInitialized.invoke(null));
            if (initialized) {
                break;
            }
            Thread.sleep(250L);
        }
        System.out.println("[smoke] initialized=" + initialized);

        Method selfDestruct = bootstrap.getMethod("selfDestruct");
        selfDestruct.invoke(null);
        System.out.println("[smoke] selfDestruct returned");
        System.out.flush();
        Thread.sleep(4000L);
        System.out.println("[smoke] exiting");
        System.exit(0);
    }
}
