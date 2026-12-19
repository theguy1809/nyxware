import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Structural link checker for the in-memory payload.
 *
 * It verifies that every class, method and field referenced by the payload is
 * present in either the payload itself, build/mc-srg.jar, Forge or the Java 8
 * runtime libraries.  No classes are loaded or initialised, so it is safe to
 * run even when the Minecraft client is not running.
 */
public final class LinkCheck {
    private static final class ClassInfo {
        String name;
        String superName;
        List<String> interfaces = new ArrayList<String>();
        int access;
        final Set<String> methods = new HashSet<String>();
        final Set<String> fields = new HashSet<String>();
        final Map<String, Integer> methodAccess = new HashMap<String, Integer>();
    }

    private static final Map<String, ClassInfo> INDEX = new HashMap<String, ClassInfo>();
    private static final List<String> UNRESOLVED = new ArrayList<String>();
    private static int classRefs;
    private static int methodRefs;
    private static int fieldRefs;
    private static int checkedClasses;

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("usage: LinkCheck <client.jar> <bootstrap-class-dir> <classpath>");
            System.exit(2);
        }
        File payloadJar = new File(args[0]);
        File bootstrap = new File(args[1]);
        String[] cp = args[2].split(Patterns.PATH_SEPARATOR);
        for (String entry : cp) {
            if (entry.trim().isEmpty()) continue;
            File file = new File(entry);
            if (!file.exists()) {
                System.err.println("warning: classpath entry missing: " + file);
                continue;
            }
            index(file);
        }
        Map<String, byte[]> payload = new LinkedHashMap<String, byte[]>();
        collectPayloadJar(payloadJar, payload);
        collectClasses(bootstrap, bootstrap, payload);
        for (byte[] bytes : payload.values()) {
            indexClass(bytes, true);
        }
        for (Map.Entry<String, byte[]> entry : payload.entrySet()) {
            checkPayload(entry.getKey(), entry.getValue());
            checkedClasses++;
        }
        System.out.println("LinkCheck: payload classes=" + checkedClasses +
                " classRefs=" + classRefs + " methodRefs=" + methodRefs +
                " fieldRefs=" + fieldRefs + " unresolved=" + UNRESOLVED.size());
        if (!UNRESOLVED.isEmpty()) {
            int limit = Math.min(UNRESOLVED.size(), 120);
            for (int i = 0; i < limit; i++) {
                System.err.println("  " + UNRESOLVED.get(i));
            }
            if (UNRESOLVED.size() > limit) {
                System.err.println("  ... " + (UNRESOLVED.size() - limit) + " more");
            }
            System.exit(1);
        }
    }

    private static void collectPayloadJar(File jar, Map<String, byte[]> out) throws IOException {
        ZipFile zip = new ZipFile(jar);
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class")) continue;
                if (!name.startsWith("xyz/")) continue;
                if (name.startsWith("xyz/nyxware/mixin/") && name.substring("xyz/nyxware/mixin/".length()).startsWith("Mixin")) {
                    continue;
                }
                if (name.startsWith("org/spongepowered/")) continue;
                InputStream in = zip.getInputStream(entry);
                try {
                    out.put(name.substring(0, name.length() - 6), readAll(in));
                } finally {
                    in.close();
                }
            }
        } finally {
            zip.close();
        }
    }

    private static void collectClasses(File root, File current, Map<String, byte[]> out) throws IOException {
        File[] children = current.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                collectClasses(root, child, out);
            } else if (child.getName().endsWith(".class")) {
                String rel = root.toURI().relativize(child.toURI()).getPath();
                String name = rel.substring(0, rel.length() - 6);
                out.put(name, Files.readAllBytes(child.toPath()));
            }
        }
    }

    private static void index(File file) throws IOException {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) return;
            for (File child : children) index(child);
            return;
        }
        if (!file.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) return;
        ZipFile zip = new ZipFile(file);
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class")) continue;
                if (name.startsWith("META-INF/versions/")) continue;
                InputStream in = zip.getInputStream(entry);
                try {
                    byte[] bytes = readAll(in);
                    indexClass(bytes, false);
                } finally {
                    in.close();
                }
            }
        } finally {
            zip.close();
        }
    }

    private static void indexClass(byte[] bytes, boolean forceReplace) {
        ClassReader reader = new ClassReader(bytes);
        ClassInfo info = new ClassInfo();
        info.name = reader.getClassName();
        info.superName = reader.getSuperName();
        info.access = reader.getAccess();
        if (reader.getInterfaces() != null) info.interfaces.addAll(Arrays.asList(reader.getInterfaces()));
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                info.methods.add(name + descriptor);
                info.methodAccess.put(name + descriptor, access);
                return null;
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                info.fields.add(name + ":" + descriptor);
                return null;
            }
        }, 0);
        if (forceReplace) {
            INDEX.put(info.name, info);
            return;
        }
        ClassInfo existing = INDEX.get(info.name);
        if (existing == null) {
            INDEX.put(info.name, info);
            return;
        }
        // A metadata overlay (Forge binpatches) contributes extra members to
        // an already-indexed vanilla class.  Keep the real superclass chain.
        existing.methods.addAll(info.methods);
        existing.methodAccess.putAll(info.methodAccess);
        existing.fields.addAll(info.fields);
        if ((existing.superName == null || "java/lang/Object".equals(existing.superName))
                && !"java/lang/Object".equals(info.superName)) {
            existing.superName = info.superName;
            existing.interfaces = info.interfaces;
        }
    }

    private static void checkPayload(final String className, byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        final ClassInfo self = INDEX.get(className);
        if (self == null) {
            UNRESOLVED.add("missing self metadata: " + className);
            return;
        }
        checkClass(self.superName, className, "super");
        for (String iface : self.interfaces) checkClass(iface, className, "interface");
        final boolean[] subscribeEvent = {false};
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                checkDescriptor(descriptor, className, "method " + name);
                if (exceptions != null) {
                    for (String ex : exceptions) checkClass(ex, className, "throws " + name);
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public org.objectweb.asm.AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        if ("Lnet/minecraftforge/fml/common/eventhandler/SubscribeEvent;".equals(descriptor)) {
                            subscribeEvent[0] = true;
                        }
                        return null;
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        checkClass(type, className, "type");
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fname, String fdesc) {
                        checkClass(owner, className, "field owner");
                        checkDescriptor(fdesc, className, "field " + owner + "." + fname);
                        fieldRefs++;
                        if (!hasField(owner, fname, fdesc, new HashSet<String>())) {
                            UNRESOLVED.add(className + " -> missing field " + owner + "." + fname + ":" + fdesc);
                        }
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname, String mdesc, boolean itf) {
                        checkClass(owner, className, "method owner");
                        checkDescriptor(mdesc, className, "call " + owner + "." + mname);
                        methodRefs++;
                        if (owner.startsWith("java/lang/invoke/") &&
                                (mname.startsWith("invoke") || mname.equals("metafactory") ||
                                        mname.equals("altMetafactory"))) {
                            return;
                        }
                        if (owner.startsWith("[")) {
                            // Arrays inherit Object's methods and have a special
                            // public clone(); javac emits the array owner.
                            if (mname.equals("clone") || mname.equals("equals") ||
                                    mname.equals("hashCode") || mname.equals("toString") ||
                                    mname.equals("getClass")) {
                                return;
                            }
                        }
                        if (!hasMethod(owner, mname, mdesc, new HashSet<String>())) {
                            UNRESOLVED.add(className + " -> missing method " + owner + "." + mname + mdesc);
                        }
                    }

                    @Override
                    public void visitInvokeDynamicInsn(String name, String descriptor, Handle bsm, Object... bsmArgs) {
                        checkDescriptor(descriptor, className, "indy " + name);
                        checkHandle(bsm, className);
                        for (Object arg : bsmArgs) {
                            if (arg instanceof Handle) checkHandle((Handle) arg, className);
                            else if (arg instanceof Type) checkType((Type) arg, className, "indy arg");
                        }
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof Type) checkType((Type) value, className, "ldc");
                    }

                    @Override
                    public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
                        checkDescriptor(descriptor, className, "multianewarray");
                    }

                    @Override
                    public void visitTryCatchBlock(org.objectweb.asm.Label start, org.objectweb.asm.Label end,
                            org.objectweb.asm.Label handler, String type) {
                        if (type != null) checkClass(type, className, "catch");
                    }
                };
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                checkDescriptor(descriptor, className, "field decl " + name);
                return null;
            }
        }, 0);
        if (subscribeEvent[0] && (self.access & Opcodes.ACC_PUBLIC) == 0) {
            UNRESOLVED.add(className + " declares @SubscribeEvent but the class is not public; "
                    + "Forge's generated handler in net/minecraftforge/fml/common/eventhandler "
                    + "cannot cast the listener (IllegalAccessError)");
        }
    }

    private static void checkHandle(Handle handle, String className) {
        checkClass(handle.getOwner(), className, "indy owner");
        checkDescriptor(handle.getDesc(), className, "indy handle");
    }

    private static void checkType(Type type, String className, String where) {
        if (type.getSort() == Type.ARRAY) {
            checkType(type.getElementType(), className, where);
        } else if (type.getSort() == Type.OBJECT) {
            checkClass(type.getInternalName(), className, where);
        } else if (type.getSort() == Type.METHOD) {
            checkDescriptor(type.getDescriptor(), className, where);
        }
    }

    private static void checkDescriptor(String descriptor, String className, String where) {
        try {
            Type method = Type.getType(descriptor);
            if (method.getSort() == Type.METHOD) {
                for (Type arg : method.getArgumentTypes()) checkType(arg, className, where);
                checkType(method.getReturnType(), className, where);
            } else {
                checkType(method, className, where);
            }
        } catch (RuntimeException ignored) {
        }
    }

    private static void checkClass(String internalName, String className, String where) {
        if (internalName == null) return;
        if (internalName.startsWith("[")) {
            checkType(Type.getType(internalName), className, where);
            return;
        }
        classRefs++;
        ClassInfo target = INDEX.get(internalName);
        if (target == null) {
            UNRESOLVED.add(className + " -> missing class " + internalName + " (" + where + ")");
            return;
        }
        if ((target.access & Opcodes.ACC_PUBLIC) == 0
                && !packageOf(internalName).equals(packageOf(className))) {
            UNRESOLVED.add(className + " -> inaccessible class " + internalName
                    + " (package-private, " + where + ")");
        }
    }

    private static String packageOf(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? "" : internalName.substring(0, slash);
    }

    private static boolean hasMethod(String owner, String name, String desc, Set<String> seen) {
        if (owner == null || !seen.add(owner)) return false;
        ClassInfo info = INDEX.get(owner);
        if (info == null) return false;
        if (info.methods.contains(name + desc)) return true;
        if (hasMethod(info.superName, name, desc, seen)) return true;
        for (String iface : info.interfaces) {
            if (hasMethod(iface, name, desc, seen)) return true;
        }
        return false;
    }

    private static boolean hasField(String owner, String name, String desc, Set<String> seen) {
        if (owner == null || !seen.add(owner)) return false;
        ClassInfo info = INDEX.get(owner);
        if (info == null) return false;
        if (info.fields.contains(name + ":" + desc)) return true;
        if (hasField(info.superName, name, desc, seen)) return true;
        for (String iface : info.interfaces) {
            if (hasField(iface, name, desc, seen)) return true;
        }
        return false;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static final class Patterns {
        static final String PATH_SEPARATOR = System.getProperty("path.separator");
    }
}
