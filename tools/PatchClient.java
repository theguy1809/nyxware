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
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Adds the payload hooks to the compiled client.
 *
 * 1. ModuleManager.render(String, int): the names "Knockback Delay",
 *    "Clutch", "Fullbright", "AntiVoid", "Name Hider" and "Chat Bypass"
 *    create their payload module classes before the original name switch runs.
 * 2. Hooks.onReceive(Packet, INetHandler): KnockbackDelayModule.hookReceive
 *    and BlinkModule.hookReceive run first and cancel the packet when it has
 *    to be held.
 * 3. RotationManager.<clinit>: one more provider ("Clutch", FREECAM) is
 *    appended to PROVIDERS so the clutch rotation is sent silently.
 * 4. Hooks.onUpdate() and RenderDispatcher.onRenderTick(): record each hook
 *    run and call it from the render tick when no player tick ran it.
 *
 * Only small, local bytecode edits are made.  Explicit stack map frames are
 * written where a branch target is added.
 *
 * usage: PatchClient <jar-in-out>
 */
public final class PatchClient {
    private static final String KNOCKBACK = "xyz/nyxware/module/combat/KnockbackDelayModule";
    private static final String KNOCKBACK_NAME = "Knockback Delay";
    private static final String BLINK = "xyz/nyxware/module/network/BlinkModule";
    private static final String CLUTCH = "xyz/nyxware/module/player/ClutchModule";
    private static final String CLUTCH_NAME = "Clutch";
    private static final String FULLBRIGHT = "xyz/nyxware/module/render/FullbrightModule";
    private static final String FULLBRIGHT_NAME = "Fullbright";
    private static final String ANTI_VOID = "xyz/nyxware/module/player/AntiVoidModule";
    private static final String ANTI_VOID_NAME = "AntiVoid";
    private static final String NAME_HIDER = "xyz/nyxware/module/other/NameHiderModule";
    private static final String NAME_HIDER_NAME = "Name Hider";
    private static final String CHAT_BYPASS = "xyz/nyxware/module/other/ChatBypassModule";
    private static final String CHAT_BYPASS_NAME = "Chat Bypass";
    private static final String ROTATION_MANAGER = "xyz/nyxware/util/RotationManager";
    private static final String PROVIDER = "xyz/nyxware/util/RotationManager$Provider";
    private static final String ROTATION_SOURCE = "xyz/nyxware/util/RotationSource";
    private static final String TICK_DRIVER = "xyz/nyxware/client/TickDriver";
    private static final String LEGIT = "xyz/nyxware/client/Legit";
    private static final String MODULE_CLASS = "xyz/nyxware/module/Module";
    private static final String COMPAT = "xyz/nyxware/client/Compat";
    private static final Map<String, String> MIXIN_TARGETS = new HashMap<String, String>();

    static {
        MIXIN_TARGETS.put("xyz/nyxware/mixin/IEntityPlayerSP",
                "net/minecraft/client/entity/EntityPlayerSP");
        MIXIN_TARGETS.put("xyz/nyxware/mixin/IMinecraft",
                "net/minecraft/client/Minecraft");
        MIXIN_TARGETS.put("xyz/nyxware/mixin/IPlayerControllerMP",
                "net/minecraft/client/multiplayer/PlayerControllerMP");
    }

    private static void emitRenderCheck(MethodVisitor mv, String name, String type) {
        mv.visitLdcInsn(name);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String",
                "equals", "(Ljava/lang/Object;)Z", false);
        Label next = new Label();
        mv.visitJumpInsn(Opcodes.IFEQ, next);
        mv.visitTypeInsn(Opcodes.NEW, type);
        mv.visitInsn(Opcodes.DUP);
        mv.visitVarInsn(Opcodes.ILOAD, 1);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, type, "<init>", "(I)V", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitLabel(next);
        mv.visitFrame(Opcodes.F_FULL, 2,
                new Object[] {"java/lang/String", Opcodes.INTEGER},
                0, new Object[0]);
    }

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
                        emitRenderCheck(mv, KNOCKBACK_NAME, KNOCKBACK);
                        emitRenderCheck(mv, CLUTCH_NAME, CLUTCH);
                        emitRenderCheck(mv, FULLBRIGHT_NAME, FULLBRIGHT);
                        emitRenderCheck(mv, ANTI_VOID_NAME, ANTI_VOID);
                        emitRenderCheck(mv, NAME_HIDER_NAME, NAME_HIDER);
                        emitRenderCheck(mv, CHAT_BYPASS_NAME, CHAT_BYPASS);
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
                if (name.equals("onUpdate") && desc.equals("()V")) {
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, TICK_DRIVER, "mark",
                                    "()V", false);
                        }
                    };
                }
                if (!name.equals("onReceive")
                        || !desc.equals("(Lnet/minecraft/network/Packet;Lnet/minecraft/network/INetHandler;)V")) {
                    return mv;
                }
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        Object[] locals = new Object[] {"net/minecraft/network/Packet",
                                "net/minecraft/network/INetHandler"};
                        mv.visitVarInsn(Opcodes.ALOAD, 0);
                        mv.visitVarInsn(Opcodes.ALOAD, 1);
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, KNOCKBACK, "hookReceive",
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

    private static byte[] patchRotationManager(byte[] data) {
        ClassReader reader = new ClassReader(data);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if (name.equals("request") && desc.equals("(FF)[F")) {
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        private boolean afterRotations;

                        @Override
                        public void visitMethodInsn(int opcode, String owner, String n,
                                String d, boolean itf) {
                            super.visitMethodInsn(opcode, owner, n, d, itf);
                            if (opcode == Opcodes.INVOKEVIRTUAL && owner.equals(MODULE_CLASS)
                                    && n.equals("getRotations")) {
                                afterRotations = true;
                            }
                        }

                        @Override
                        public void visitVarInsn(int opcode, int var) {
                            super.visitVarInsn(opcode, var);
                            if (afterRotations && opcode == Opcodes.ASTORE && var == 7) {
                                afterRotations = false;
                                mv.visitVarInsn(Opcodes.ALOAD, 6);
                                mv.visitVarInsn(Opcodes.ALOAD, 7);
                                mv.visitMethodInsn(Opcodes.INVOKESTATIC, LEGIT, "rotation",
                                        "(L" + MODULE_CLASS + ";[F)[F", false);
                                mv.visitVarInsn(Opcodes.ASTORE, 7);
                            }
                        }
                    };
                }
                if (!name.equals("<clinit>")) {
                    return mv;
                }
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitIntInsn(int opcode, int operand) {
                        if (opcode == Opcodes.BIPUSH && operand == 17) {
                            super.visitIntInsn(opcode, 18);
                        } else {
                            super.visitIntInsn(opcode, operand);
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName,
                            String fieldDesc) {
                        if (opcode == Opcodes.PUTSTATIC && owner.equals(ROTATION_MANAGER)
                                && fieldName.equals("PROVIDERS")) {
                            mv.visitInsn(Opcodes.DUP);
                            mv.visitIntInsn(Opcodes.BIPUSH, 17);
                            mv.visitTypeInsn(Opcodes.NEW, PROVIDER);
                            mv.visitInsn(Opcodes.DUP);
                            mv.visitLdcInsn("Clutch");
                            mv.visitInsn(Opcodes.ICONST_1);
                            mv.visitFieldInsn(Opcodes.GETSTATIC, ROTATION_SOURCE, "FREECAM",
                                    "L" + ROTATION_SOURCE + ";");
                            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, PROVIDER, "<init>",
                                    "(Ljava/lang/String;ZL" + ROTATION_SOURCE + ";)V", false);
                            mv.visitInsn(Opcodes.AASTORE);
                        }
                        super.visitFieldInsn(opcode, owner, fieldName, fieldDesc);
                    }
                };
            }
        };
        reader.accept(visitor, 0);
        return writer.toByteArray();
    }

    private static byte[] patchRenderDispatcher(byte[] data) {
        ClassReader reader = new ClassReader(data);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                if (!name.equals("onRenderTick")
                        || !desc.equals("(Lnet/minecraftforge/fml/common/gameevent/TickEvent$RenderTickEvent;)V")) {
                    return mv;
                }
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitCode() {
                        super.visitCode();
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, TICK_DRIVER, "onRenderTick",
                                "()V", false);
                    }
                };
            }
        };
        reader.accept(visitor, 0);
        return writer.toByteArray();
    }

    private static Object[] mapFrame(Object[] types, int count) {
        if (types == null) {
            return null;
        }
        Object[] out = new Object[count];
        for (int i = 0; i < count; i++) {
            Object value = types[i];
            if (value instanceof String) {
                String target = MIXIN_TARGETS.get(value);
                if (target != null) {
                    value = target;
                }
            }
            out[i] = value;
        }
        return out;
    }

    /**
     * Replaces mixin accessor interface calls (IEntityPlayerSP, IMinecraft,
     * IPlayerControllerMP) with static calls into xyz.nyxware.client.Compat.
     * The interfaces are only implemented when the Mixin transformer ran on
     * the game class; when the game was injected after EntityPlayerSP and
     * PlayerControllerMP loaded (optifine replaces the controller class), the
     * interface casts throw ClassCastException.  The receiver is passed as the
     * first Object argument of the Compat method.
     */
    private static byte[] patchMixinCompat(byte[] data) {
        ClassReader reader = new ClassReader(data);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc,
                    String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String n,
                            String d, boolean itf) {
                        String target = MIXIN_TARGETS.get(owner);
                        if (opcode == Opcodes.INVOKEINTERFACE && target != null) {
                            String newDesc = "(Ljava/lang/Object;" + d.substring(1);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, COMPAT, n,
                                    newDesc, false);
                        } else {
                            super.visitMethodInsn(opcode, owner, n, d, itf);
                        }
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        String target = MIXIN_TARGETS.get(type);
                        if (opcode == Opcodes.CHECKCAST && target != null) {
                            super.visitTypeInsn(opcode, target);
                        } else {
                            super.visitTypeInsn(opcode, type);
                        }
                    }

                    @Override
                    public void visitFrame(int type, int numLocal, Object[] local,
                            int numStack, Object[] stack) {
                        super.visitFrame(type, numLocal, mapFrame(local, numLocal),
                                numStack, mapFrame(stack, numStack));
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
                    data = patchMixinCompat(patchReceive(data));
                    patched++;
                } else if (name.equals("xyz/nyxware/util/RotationManager.class")) {
                    data = patchRotationManager(data);
                    patched++;
                } else if (name.equals("xyz/nyxware/client/RenderDispatcher.class")) {
                    data = patchRenderDispatcher(data);
                    patched++;
                } else if (name.equals("xyz/nyxware/util/MoveUtils.class")
                        || name.equals("xyz/nyxware/util/PlayerUtils.class")) {
                    data = patchMixinCompat(data);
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
        if (patched != 6) {
            System.err.println("patch: expected 6 classes, patched " + patched);
            temp.delete();
            System.exit(1);
        }
        if (!temp.renameTo(jar)) {
            java.nio.file.Files.move(temp.toPath(), jar.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        System.out.println("patch: hooks installed -> " + jar);
    }
}
