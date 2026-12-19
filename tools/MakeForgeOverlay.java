import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.FileOutputStream;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * Produces a tiny metadata overlay for members that Forge's 1.8.9 binary
 * patches add to vanilla Minecraft classes.  LinkCheck merges this overlay on
 * top of build/mc-srg.jar, so references from the Nyxware payload resolve to the
 * same methods the production Forge client supplies at runtime.
 */
public final class MakeForgeOverlay {
    private static final String[][] METHODS = {
            {"net/minecraft/entity/Entity", "canRiderInteract", "()Z"},
            {"net/minecraft/item/Item", "getRegistryName", "()Ljava/lang/String;"},
            {"net/minecraft/item/Item", "getMetadata", "(Lnet/minecraft/item/ItemStack;)I"},
            {"net/minecraft/block/Block", "getRegistryName", "()Ljava/lang/String;"},
            {"net/minecraft/world/World", "isSideSolid",
                    "(Lnet/minecraft/util/BlockPos;Lnet/minecraft/util/EnumFacing;Z)Z"}
    };

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: MakeForgeOverlay <out.jar>");
            System.exit(2);
        }
        java.util.Map<String, java.util.List<String[]>> grouped =
                new java.util.LinkedHashMap<String, java.util.List<String[]>>();
        for (String[] m : METHODS) {
            java.util.List<String[]> list = grouped.get(m[0]);
            if (list == null) {
                list = new java.util.ArrayList<String[]>();
                grouped.put(m[0], list);
            }
            list.add(m);
        }
        JarOutputStream out = new JarOutputStream(new FileOutputStream(args[0]));
        try {
            for (java.util.Map.Entry<String, java.util.List<String[]>> entry : grouped.entrySet()) {
                String owner = entry.getKey();
                ClassWriter cw = new ClassWriter(0);
                cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, owner, null,
                        "java/lang/Object", null);
                MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
                init.visitCode();
                init.visitVarInsn(Opcodes.ALOAD, 0);
                init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
                init.visitInsn(Opcodes.RETURN);
                init.visitMaxs(1, 1);
                init.visitEnd();
                for (String[] m : entry.getValue()) {
                    MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, m[1], m[2], null, null);
                    mv.visitCode();
                    Type ret = Type.getReturnType(m[2]);
                    if (ret.getSort() == Type.VOID) {
                        mv.visitInsn(Opcodes.RETURN);
                    } else if (ret.getSort() == Type.BOOLEAN || ret.getSort() == Type.INT ||
                            ret.getSort() == Type.BYTE || ret.getSort() == Type.CHAR ||
                            ret.getSort() == Type.SHORT) {
                        mv.visitInsn(Opcodes.ICONST_0);
                        mv.visitInsn(Opcodes.IRETURN);
                    } else if (ret.getSort() == Type.LONG) {
                        mv.visitInsn(Opcodes.LCONST_0);
                        mv.visitInsn(Opcodes.LRETURN);
                    } else if (ret.getSort() == Type.FLOAT) {
                        mv.visitInsn(Opcodes.FCONST_0);
                        mv.visitInsn(Opcodes.FRETURN);
                    } else if (ret.getSort() == Type.DOUBLE) {
                        mv.visitInsn(Opcodes.DCONST_0);
                        mv.visitInsn(Opcodes.DRETURN);
                    } else {
                        mv.visitInsn(Opcodes.ACONST_NULL);
                        mv.visitInsn(Opcodes.ARETURN);
                    }
                    mv.visitMaxs(2, 8);
                    mv.visitEnd();
                }
                cw.visitEnd();
                out.putNextEntry(new JarEntry(owner + ".class"));
                out.write(cw.toByteArray());
                out.closeEntry();
            }
        } finally {
            out.close();
        }
        System.out.println("Forge overlay: " + METHODS.length + " patched methods -> " + args[0]);
    }
}
