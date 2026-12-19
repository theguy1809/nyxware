package xyz.nyxware.inject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;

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

            Thread.currentThread().setContextClassLoader((ClassLoader) launchLoader);
            installed = true;
            System.out.println("[NyxwareNative] in-memory resource handler installed (" +
                    MemoryAssets.paths().length + " assets)");
        } catch (Throwable t) {
            System.err.println("[NyxwareNative] failed to install memory resources:");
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
            final byte[] data = MemoryAssets.get(path);
            if (data == null) {
                throw new IOException("resource not found: " + path);
            }
            return new URLConnection(url) {
                private boolean connected;

                @Override
                public void connect() {
                    connected = true;
                }

                @Override
                public InputStream getInputStream() {
                    connected = true;
                    return new ByteArrayInputStream(data);
                }

                @Override
                public int getContentLength() {
                    return data.length;
                }

                @Override
                public long getContentLengthLong() {
                    return data.length;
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
