import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Adds the Knockback Delay, Blink and Backtrack hooks to the compiled client.
 *
 * 1. ModuleManager.render(String, int): the name "Knockback Delay" creates a
 *    KnockbackDelayModule before the original name switch runs.
 * 2. Hooks.onReceive(Packet, INetHandler): KnockbackDelayModule.hookReceive
 *    and BlinkModule.hookReceive run first and cancel the packet when it has
 *    to be held.
 *
 * Only new code at the method entry is added; an explicit stack map frame is
 * written for the original entry so the rest of the method stays valid.
 *
 * usage: PatchClient <jar-in-out>
 */
public final class PatchClient {
    private static final String MODULE = "xyz/nyxware/module/combat/KnockbackDelayModule";
    private static final String MODULE_NAME = "Knockback Delay";
    private static final String BLINK = "xyz/nyxware/module/network/BlinkModule";

    private static byte[] patchRender(byte[] data) {
        ClassReader reader = new ClassReader(data);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if (!name.equals("render")
                        || !desc.equals("(Ljava/lang/String;I)Lxyz/nyxware/module/Module;")) {
                    return mv;
                }
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        mv.visitLdcInsn(MODULE_NAME);
                        mv.visitVarInsn(Opcodes.ALOAD, 0);
                        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String",
                                "equals", "(Ljava/lang/Object;)Z", false);
                        Label original = new Label();
                        mv.visitJumpInsn(Opcodes.IFEQ, original);
                        mv.visitTypeInsn(Opcodes.NEW, MODULE);
                        mv.visitInsn(Opcodes.DUP);
                        mv.visitVarInsn(Opcodes.ILOAD, 1);
                        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, MODULE, "<init>", "(I)V", false);
                        mv.visitInsn(Opcodes.ARETURN);
                        mv.visitLabel(original);
                        mv.visitFrame(Opcodes.F_FULL, 2,
                                new Object[]{"java/lang/String", Opcodes.INTEGER},
                                0, new Object[0]);
                    }
                };
            }
        };
        reader.accept(visitor, 0);
        return writer.toByteArray();
    }

    private static byte[] patchReceive(byte[] data) {
        ClassReader reader = new ClassReader(data);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if (!name.equals("onReceive")
                        || !desc.equals("(Lnet/minecraft/network/Packet;Lnet/minecraft/network/INetHandler;)V")) {
                    return mv;
                }
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        Object[] locals = new Object[]{"net/minecraft/network/Packet",
                                "net/minecraft/network/INetHandler"};
                        mv.visitVarInsn(Opcodes.ALOAD, 0);
                        mv.visitVarInsn(Opcodes.ALOAD, 1);
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, MODULE, "hookReceive",
                                "(Lnet/minecraft/network/Packet;Lnet/minecraft/network/INetHandler;)Z",
                                false);
                        Label afterKnockback = new Label();
                        mv.visitJumpInsn(Opcodes.IFEQ, afterKnockback);
                        mv.visitInsn(Opcodes.RETURN);
                        mv.visitLabel(afterKnockback);
                        mv.visitFrame(Opcodes.F_FULL, 2, locals, 0, new Object[0]);
                        mv.visitVarInsn(Opcodes.ALOAD, 0);
                        mv.visitVarInsn(Opcodes.ALOAD, 1);
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, BLINK, "hookReceive",
                                "(Lnet/minecraft/network/Packet;Lnet/minecraft/network/INetHandler;)Z",
                                false);
                        Label original = new Label();
                        mv.visitJumpInsn(Opcodes.IFEQ, original);
                        mv.visitInsn(Opcodes.RETURN);
                        mv.visitLabel(original);
                        mv.visitFrame(Opcodes.F_FULL, 2, locals, 0, new Object[0]);
                    }
                };
            }
        };
        reader.accept(visitor, 0);
        return writer.toByteArray();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("usage: PatchClient <jar>");
            System.exit(2);
        }
        File jar = new File(args[0]);
        File temp = new File(args[0] + ".tmp");
        int patched = 0;
        ZipFile zip = new ZipFile(jar);
        ZipOutputStream out = new ZipOutputStream(new FileOutputStream(temp));
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                byte[] data = entry.isDirectory() ? new byte[0] : readAll(zip.getInputStream(entry));
                if (name.equals("xyz/nyxware/module/ModuleManager.class")) {
                    data = patchRender(data);
                    patched++;
                } else if (name.equals("xyz/nyxware/hook/Hooks.class")) {
                    data = patchReceive(data);
                    patched++;
                }
                ZipEntry copy = new ZipEntry(name);
                copy.setTime(entry.getTime());
                out.putNextEntry(copy);
                if (!entry.isDirectory()) {
                    out.write(data);
                }
                out.closeEntry();
            }
        } finally {
            out.close();
            zip.close();
        }
        if (patched != 2) {
            System.err.println("patch: expected 2 classes, patched " + patched);
            temp.delete();
            System.exit(1);
        }
        if (!temp.renameTo(jar)) {
            java.nio.file.Files.move(temp.toPath(), jar.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        System.out.println("patch: module hook and receive hook installed -> " + jar);
    }
}
