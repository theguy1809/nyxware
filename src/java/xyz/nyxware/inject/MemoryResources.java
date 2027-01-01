package xyz.nyxware.inject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.Map;

/**
 * Serves the original nyxware assets (modules.json and cape textures) from
 * the generated MemoryAssets class.  A mem: URL is added to the live
 * LaunchClassLoader so ModuleManager.class.getResourceAsStream("/assets/...")
 * resolves without unpacking a jar to disk.
 */
public final class MemoryResources {
    private static volatile boolean installed;

    private MemoryResources() {
    }

    public static synchronized void install() {
        if (installed) {
            return;
        }
        try {
            Class<?> launchClass = Class.forName("net.minecraft.launchwrapper.Launch", true,
                    MemoryResources.class.getClassLoader());
            Object launchLoader = launchClass.getField("classLoader").get(null);
            if (launchLoader == null) {
                throw new IllegalStateException("Launch.classLoader is null");
            }

            URL root = new URL(null, "mem:/", new Handler());
            Method addURL;
            try {
                addURL = launchLoader.getClass().getMethod("addURL", URL.class);
            } catch (NoSuchMethodException ignored) {
                addURL = Class.forName("java.net.URLClassLoader").getDeclaredMethod("addURL", URL.class);
                addURL.setAccessible(true);
            }
            addURL.invoke(launchLoader, root);
            // MixinService is loaded by the game classloader (the loader of
            // Launch.class), so its ServiceLoader also needs the mem: URL to
            // find META-INF/services.
            Class<?> launchClassObject = Class.forName("net.minecraft.launchwrapper.Launch", true,
                    launchLoader.getClass().getClassLoader());
            ClassLoader gameLoader = launchClassObject.getClassLoader();
            if (gameLoader == null) {
                gameLoader = ClassLoader.getSystemClassLoader();
            }
            if (gameLoader != launchLoader && gameLoader instanceof URLClassLoader) {
                try {
                    Method systemAdd = URLClassLoader.class.getDeclaredMethod("addURL", URL.class);
                    systemAdd.setAccessible(true);
                    systemAdd.invoke(gameLoader, root);
                } catch (Throwable t) {
                    System.err.println("[NyxwareNative] game addURL failed:");
                    t.printStackTrace(System.err);
                }
            }

            Thread.currentThread().setContextClassLoader((ClassLoader) launchLoader);
            installed = true;
            System.out.println("[NyxwareNative] in-memory resource handler installed (" +
                    MemoryAssets.paths().length + " assets)");
        } catch (Throwable t) {
            System.err.println("[NyxwareNative] failed to install memory resources:");
            t.printStackTrace(System.err);
        }
    }

    /**
     * Makes deferred payload classes readable by Mixin before they are
     * defined.  LaunchClassLoader.getClassBytes checks resourceCache first, so
     * Mixin can parse mixin and target bytecode without loading any class (and
     * without marking targets as already loaded).
     */
    @SuppressWarnings("unchecked")
    public static synchronized void prepareMixinAccess() {
        try {
            Class<?> launchClass = Class.forName("net.minecraft.launchwrapper.Launch", true,
                    MemoryResources.class.getClassLoader());
            Object loader = launchClass.getField("classLoader").get(null);
            if (loader == null) {
                return;
            }
            String[] names = NativeBridge.classNamesOrNull();
            if (names == null) {
                System.out.println("[NyxwareNative] mixin class access skipped (native bridge unavailable)");
                return;
            }
            Field resourceField = loader.getClass().getDeclaredField("resourceCache");
            resourceField.setAccessible(true);
            Map<Object, Object> resources = (Map<Object, Object>) resourceField.get(loader);
            Field negativeField = loader.getClass().getDeclaredField("negativeResourceCache");
            negativeField.setAccessible(true);
            java.util.Set<Object> negative = (java.util.Set<Object>) negativeField.get(loader);
            ClassLoader gameLoader = launchClass.getClassLoader();
            if (gameLoader == null) {
                gameLoader = ClassLoader.getSystemClassLoader();
            }
            ClassLoader launchLoader = (ClassLoader) loader;
            defineMissingPackages(names, launchLoader, gameLoader);
            int bytesCount = 0;
            for (String internal : names) {
                if (internal == null || !internal.startsWith("xyz/nyxware/")) {
                    continue;
                }
                String name = internal.replace('/', '.');
                byte[] bytes = NativeBridge.classBytesOrNull(internal);
                if (bytes != null) {
                    resources.put(name, bytes);
                    negative.remove(name);
                    bytesCount++;
                }
            }
            System.out.println("[NyxwareNative] mixin class bytes prepared: " + bytesCount);
        } catch (Throwable t) {
            System.err.println("[NyxwareNative] mixin class access preparation failed:");
            t.printStackTrace(System.err);
        }
    }

    /**
     * JNI DefineClass does not create java.lang.Package objects.  Mixin and
     * other library code call Class.getPackage().getName(), so define every
     * package that the payload classes live in.
     */
    private static void defineMissingPackages(String[] names, ClassLoader launchLoader,
            ClassLoader gameLoader) {
        try {
            Method definePackage = ClassLoader.class.getDeclaredMethod("definePackage",
                    String.class, String.class, String.class, String.class,
                    String.class, String.class, String.class, URL.class);
            definePackage.setAccessible(true);
            java.util.Set<String> seen = new java.util.HashSet<String>();
            for (String internal : names) {
                if (internal == null) {
                    continue;
                }
                int slash = internal.lastIndexOf('/');
                if (slash <= 0) {
                    continue;
                }
                String packageName = internal.substring(0, slash).replace('/', '.');
                if (!seen.add(packageName)) {
                    continue;
                }
                ClassLoader target = internal.startsWith("org/spongepowered/")
                        ? gameLoader : launchLoader;
                try {
                    definePackage.invoke(target, packageName, null, null, null, null, null, null, null);
                } catch (Throwable ignored) {
                    // The loader may already have defined this package.
                }
            }
        } catch (Throwable t) {
            System.err.println("[NyxwareNative] package definition failed:");
            t.printStackTrace(System.err);
        }
    }

    private static final class Handler extends URLStreamHandler {
        @Override
        protected URLConnection openConnection(URL url) throws IOException {
            String path = url.getPath();
            if (path == null) {
                path = url.getFile();
            }
            while (path != null && path.startsWith("/")) {
                path = path.substring(1);
            }
            byte[] data = MemoryAssets.get(path);
            if (data == null && path != null && path.endsWith(".class")) {
                data = NativeBridge.classBytesOrNull(path.substring(0, path.length() - 6));
            }
            if (data == null) {
                throw new IOException("resource not found: " + path);
            }
            final byte[] resolved = data;
            return new URLConnection(url) {
                private boolean connected;

                @Override
                public void connect() {
                    connected = true;
                }

                @Override
                public InputStream getInputStream() {
                    connected = true;
                    return new ByteArrayInputStream(resolved);
                }

                @Override
                public int getContentLength() {
                    return resolved.length;
                }

                @Override
                public long getContentLengthLong() {
                    return resolved.length;
                }

                @Override
                public long getLastModified() {
                    return 0L;
                }

                @Override
                public String getContentType() {
                    String p = url.getPath();
                    if (p != null && p.endsWith(".json")) {
                        return "application/json";
                    }
                    if (p != null && p.endsWith(".png")) {
                        return "image/png";
                    }
                    return "application/octet-stream";
                }
            };
        }
    }
}
