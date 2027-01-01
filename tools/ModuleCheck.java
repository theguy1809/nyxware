import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Static probe of the module classes against assets/clickgui/modules.json.
 *
 * For every class below xyz/nyxware/module that extends Module, the probe
 * reads the module display name from its constructor and every setting name
 * passed to ModuleManager.setting(...), together with the setting type cast
 * that follows.  It then checks that:
 *   - every module class has a modules.json entry (except internal modules),
 *   - every modules.json entry has a module class,
 *   - every setting the class links exists in its JSON entry with the same type.
 *
 * A missing setting makes Module.link() throw IllegalStateException when the
 * module loads, so this check fails the build before that can happen.
 *
 * usage: ModuleCheck <patched-jar>
 */
public final class ModuleCheck {
    private static final String MODULE = "xyz/nyxware/module/Module";
    private static final String MANAGER = "xyz/nyxware/module/ModuleManager";
    private static final String ENTRY = "assets/clickgui/modules.json";
    private static final Set<String> INTERNAL = new HashSet<String>();

    static {
        INTERNAL.add("xyz/nyxware/module/ProfileModule");
        INTERNAL.add("xyz/nyxware/module/ProfileManagerModule");
        INTERNAL.add("xyz/nyxware/module/ScriptManagerModule");
        INTERNAL.add("xyz/nyxware/module/render/ShadersModule");
    }

    private static final class ModuleInfo {
        String className;
        String superName;
        String displayName;
        final Map<String, String> settings = new LinkedHashMap<String, String>();
    }

    private static final class Scanner extends ClassVisitor {
        private final ModuleInfo info;

        Scanner(ModuleInfo info) {
            super(Opcodes.ASM9);
            this.info = info;
        }

        @Override
        public void visit(int version, int access, String name, String signature,
                          String superName, String[] interfaces) {
            info.className = name;
            info.superName = superName;
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String desc,
                                         String signature, String[] exceptions) {
            final boolean ctor = name.equals("<init>");
            return new MethodVisitor(Opcodes.ASM9) {
                private String lastString;
                private String pendingSetting;

                @Override
                public void visitLdcInsn(Object value) {
                    if (value instanceof String) {
                        lastString = (String) value;
                    }
                }

                @Override
                public void visitMethodInsn(int opcode, String owner, String n, String d,
                                            boolean itf) {
                    if (ctor && opcode == Opcodes.INVOKESPECIAL && owner.equals(MODULE)
                            && n.equals("<init>") && info.displayName == null
                            && lastString != null) {
                        info.displayName = lastString;
                    }
                    if (opcode == Opcodes.INVOKESTATIC && owner.equals(MANAGER)
                            && n.equals("setting") && lastString != null) {
                        info.settings.put(lastString, "?");
                        pendingSetting = lastString;
                        lastString = null;
                    }
                }

                @Override
                public void visitTypeInsn(int opcode, String type) {
                    if (opcode == Opcodes.CHECKCAST && pendingSetting != null) {
                        info.settings.put(pendingSetting, type);
                        pendingSetting = null;
                    }
                }
            };
        }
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

    private static boolean isModuleClass(String name, Map<String, String> supers) {
        String current = name;
        for (int depth = 0; depth < 16 && current != null; ++depth) {
            if (current.equals(MODULE)) {
                return true;
            }
            current = supers.get(current);
        }
        return false;
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("usage: ModuleCheck <patched-jar>");
            System.exit(2);
        }
        ZipFile zip = new ZipFile(args[0]);
        Map<String, ModuleInfo> infos = new HashMap<String, ModuleInfo>();
        Map<String, String> supers = new HashMap<String, String>();
        JsonArray modules = null;
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.equals(ENTRY)) {
                    modules = new JsonParser().parse(new InputStreamReader(
                            zip.getInputStream(entry), StandardCharsets.UTF_8)).getAsJsonArray();
                    continue;
                }
                if (!name.startsWith("xyz/nyxware/module/") || !name.endsWith(".class")) {
                    continue;
                }
                ModuleInfo info = new ModuleInfo();
                new ClassReader(readAll(zip.getInputStream(entry))).accept(
                        new Scanner(info), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                infos.put(info.className, info);
                supers.put(info.className, info.superName);
            }
        } finally {
            zip.close();
        }
        if (modules == null) {
            System.err.println("ModuleCheck: " + ENTRY + " not found");
            System.exit(1);
        }

        // Settings linked from a nested class belong to the outer module class.
        for (ModuleInfo nested : new ArrayList<ModuleInfo>(infos.values())) {
            int dollar = nested.className.indexOf('$');
            if (dollar < 0) {
                continue;
            }
            ModuleInfo outer = infos.get(nested.className.substring(0, dollar));
            if (outer != null) {
                for (Map.Entry<String, String> entry : nested.settings.entrySet()) {
                    if (!outer.settings.containsKey(entry.getKey())) {
                        outer.settings.put(entry.getKey(), entry.getValue());
                    }
                }
            }
        }

        Map<String, List<String>> classes = new HashMap<String, List<String>>();
        for (ModuleInfo info : infos.values()) {
            if (info.className.indexOf('$') >= 0 || info.displayName == null
                    || !isModuleClass(info.className, supers)) {
                continue;
            }
            List<String> list = classes.get(info.displayName);
            if (list == null) {
                list = new ArrayList<String>();
                classes.put(info.displayName, list);
            }
            list.add(info.className);
        }

        Map<String, JsonObject> byName = new HashMap<String, JsonObject>();
        for (JsonElement element : modules) {
            JsonObject module = element.getAsJsonObject();
            byName.put(module.get("name").getAsString(), module);
        }

        List<String> errors = new ArrayList<String>();
        int checkedModules = 0;
        int checkedSettings = 0;
        for (ModuleInfo info : infos.values()) {
            if (info.className.indexOf('$') >= 0 || info.displayName == null
                    || !isModuleClass(info.className, supers)) {
                continue;
            }
            if (INTERNAL.contains(info.className)) {
                continue;
            }
            ++checkedModules;
            JsonObject module = byName.get(info.displayName);
            if (module == null) {
                errors.add("module class " + info.className + " (\"" + info.displayName
                        + "\") has no modules.json entry");
                continue;
            }
            Map<String, String> jsonSettings = new HashMap<String, String>();
            if (module.has("settings") && module.get("settings").isJsonArray()) {
                for (JsonElement element : module.getAsJsonArray("settings")) {
                    JsonObject setting = element.getAsJsonObject();
                    if (!setting.has("name") || !setting.has("t")) {
                        continue;
                    }
                    jsonSettings.put(setting.get("name").getAsString(),
                            setting.get("t").getAsString());
                }
            }
            for (Map.Entry<String, String> required : info.settings.entrySet()) {
                ++checkedSettings;
                String settingName = required.getKey();
                String type = required.getValue();
                String jsonType = jsonSettings.get(settingName);
                if (jsonType == null) {
                    errors.add("module \"" + info.displayName + "\" (" + info.className
                            + ") links setting \"" + settingName
                            + "\" that modules.json does not have");
                    continue;
                }
                if (!compatible(type, jsonType)) {
                    errors.add("module \"" + info.displayName + "\" setting \"" + settingName
                            + "\" is " + jsonType + " in modules.json but " + type
                            + " in " + info.className);
                }
            }
        }
        for (Map.Entry<String, JsonObject> entry : byName.entrySet()) {
            String name = entry.getKey();
            List<String> list = classes.get(name);
            if (list == null || list.isEmpty()) {
                boolean internal = false;
                for (String cls : INTERNAL) {
                    ModuleInfo info = infos.get(cls);
                    if (info != null && name.equals(info.displayName)) {
                        internal = true;
                        break;
                    }
                }
                if (!internal) {
                    errors.add("modules.json entry \"" + name + "\" has no module class");
                }
            }
        }

        if (!errors.isEmpty()) {
            System.out.println("ModuleCheck: " + errors.size() + " problem(s)");
            for (String error : errors) {
                System.out.println("  - " + error);
            }
            System.exit(1);
        }
        System.out.println("ModuleCheck: " + checkedModules + " modules, " + checkedSettings
                + " linked settings, " + byName.size() + " modules.json entries, 0 problems");
    }

    private static boolean compatible(String type, String jsonType) {
        if (type == null) {
            return true;
        }
        if (type.endsWith("/ButtonSetting")) {
            return "toggle".equals(jsonType) || "button".equals(jsonType);
        }
        if (type.endsWith("/SliderSetting")) {
            return "slider".equals(jsonType) || "mode".equals(jsonType);
        }
        if (type.endsWith("/DescriptionSetting")) {
            return "desc".equals(jsonType);
        }
        return true;
    }
}
