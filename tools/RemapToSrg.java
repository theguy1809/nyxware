import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Rewrites MCP member names (getMinecraft, addScheduledTask, currentScreen, ...)
 * to the SRG names used by production 1.8.9 Forge jars (func_71410_x,
 * func_152344_a, field_71462_r, ...).
 *
 * Build/mc-srg.jar supplies the class hierarchy while the MCP stable CSV files
 * supply the SRG<->MCP name pairs.  Class names are already MCP names in both
 * the client jar and mc-srg.jar, so only member names change.
 */
public final class RemapToSrg {
    private static final class ClassInfo {
        String name;
        String superName;
        List<String> interfaces = new ArrayList<String>();
        final Map<String, String> methods = new HashMap<String, String>();
        final Map<String, String> fields = new HashMap<String, String>();
    }

    private static final Map<String, ClassInfo> CLASSES = new HashMap<String, ClassInfo>();
    private static final Map<String, String> METHOD_SRG_TO_MCP = new HashMap<String, String>();
    private static final Map<String, String> FIELD_SRG_TO_MCP = new HashMap<String, String>();

    public static void main(String[] args) throws Exception {
        if (args.length < 5) {
            System.err.println("usage: RemapToSrg <inputDir> <outputDir> <mc-srg.jar> <methods.csv> <fields.csv>");
            System.exit(2);
        }
        File input = new File(args[0]);
        File output = new File(args[1]);
        File mcJar = new File(args[2]);
        readCsv(new File(args[3]), METHOD_SRG_TO_MCP);
        readCsv(new File(args[4]), FIELD_SRG_TO_MCP);
        loadClasses(mcJar);
        if (!input.isDirectory()) {
            throw new IllegalArgumentException("input must be a directory: " + input);
        }
        int[] counts = new int[3];
        remapDirectory(input, input, output, counts);
        System.out.println("SRG remap: files=" + counts[0] + " methods=" + counts[1] + " fields=" + counts[2]);
    }

    private static void readCsv(File file, Map<String, String> out) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
        try {
            String line = in.readLine();
            while ((line = in.readLine()) != null) {
                int a = line.indexOf(',');
                if (a <= 0) continue;
                int b = line.indexOf(',', a + 1);
                if (b < 0) b = line.length();
                String srg = line.substring(0, a).trim();
                String mcp = line.substring(a + 1, b).trim();
                if (!srg.isEmpty() && !mcp.isEmpty()) {
                    out.put(srg, mcp);
                }
            }
        } finally {
            in.close();
        }
    }

    private static void loadClasses(File jar) throws IOException {
        ZipFile zip = new ZipFile(jar);
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().endsWith(".class")) continue;
                InputStream in = zip.getInputStream(entry);
                try {
                    ClassReader reader = new ClassReader(in);
                    ClassInfo info = new ClassInfo();
                    info.name = reader.getClassName();
                    info.superName = reader.getSuperName();
                    if (reader.getInterfaces() != null) {
                        info.interfaces.addAll(Arrays.asList(reader.getInterfaces()));
                    }
                    CLASSES.put(info.name, info);
                    // A second pass over methods/fields needs the raw reader;
                    // ClassReader can be re-accepted, so stash the bytes.
                    byte[] bytes = readAll(zip.getInputStream(entry));
                    ClassReader detail = new ClassReader(bytes);
                    detail.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                        @Override
                        public org.objectweb.asm.MethodVisitor visitMethod(int access, String name, String desc,
                                String signature, String[] exceptions) {
                            String mcp = METHOD_SRG_TO_MCP.get(name);
                            if (mcp != null) {
                                info.methods.put(mcp + desc, name);
                            }
                            return null;
                        }

                        @Override
                        public org.objectweb.asm.FieldVisitor visitField(int access, String name, String desc,
                                String signature, Object value) {
                            String mcp = FIELD_SRG_TO_MCP.get(name);
                            if (mcp != null) {
                                info.fields.put(mcp + ":" + desc, name);
                            }
                            return null;
                        }
                    }, 0);
                } finally {
                    in.close();
                }
            }
        } finally {
            zip.close();
        }
    }

    private static void remapDirectory(File root, File current, File outputRoot, int[] counts) throws IOException {
        File[] children = current.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                remapDirectory(root, child, outputRoot, counts);
            } else if (child.getName().endsWith(".class")) {
                String relative = root.toURI().relativize(child.toURI()).getPath();
                File target = new File(outputRoot, relative);
                File parent = target.getParentFile();
                if (parent != null) parent.mkdirs();
                byte[] bytes = readAll(new FileInputStream(child));
                ClassReader reader = new ClassReader(bytes);
                final int[] hit = new int[2];
                ClassWriter writer = new ClassWriter(0);
                Remapper remapper = new Remapper() {
                    @Override
                    public String map(String internalName) {
                        return internalName;
                    }

                    @Override
                    public String mapMethodName(String owner, String name, String descriptor) {
                        String mapped = findMethod(owner, name, descriptor, new HashSet<String>());
                        if (mapped != null && !mapped.equals(name)) {
                            hit[0]++;
                            return mapped;
                        }
                        return name;
                    }

                    @Override
                    public String mapFieldName(String owner, String name, String descriptor) {
                        String mapped = findField(owner, name, descriptor, new HashSet<String>());
                        if (mapped != null && !mapped.equals(name)) {
                            hit[1]++;
                            return mapped;
                        }
                        return name;
                    }
                };
                reader.accept(new ClassRemapper(writer, remapper), 0);
                FileOutputStream out = new FileOutputStream(target);
                try {
                    out.write(writer.toByteArray());
                } finally {
                    out.close();
                }
                counts[0]++;
                counts[1] += hit[0];
                counts[2] += hit[1];
            }
        }
    }

    private static String findMethod(String owner, String name, String desc, Set<String> seen) {
        if (owner == null || !seen.add(owner)) return null;
        ClassInfo info = CLASSES.get(owner);
        if (info == null) return null;
        String mapped = info.methods.get(name + desc);
        if (mapped != null) return mapped;
        mapped = findMethod(info.superName, name, desc, seen);
        if (mapped != null) return mapped;
        for (String iface : info.interfaces) {
            mapped = findMethod(iface, name, desc, seen);
            if (mapped != null) return mapped;
        }
        return null;
    }

    private static String findField(String owner, String name, String desc, Set<String> seen) {
        if (owner == null || !seen.add(owner)) return null;
        ClassInfo info = CLASSES.get(owner);
        if (info == null) return null;
        String mapped = info.fields.get(name + ":" + desc);
        if (mapped != null) return mapped;
        mapped = findField(info.superName, name, desc, seen);
        if (mapped != null) return mapped;
        for (String iface : info.interfaces) {
            mapped = findField(iface, name, desc, seen);
            if (mapped != null) return mapped;
        }
        return null;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
