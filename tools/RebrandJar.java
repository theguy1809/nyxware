import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Renames the legacy client packages and branding inside a client jar.
 *
 * Class entries, class references, string constants, text resources and asset
 * file names are rewritten in one pass.  Vendored libraries (org/**) are copied
 * byte for byte.
 *
 * The legacy names only exist inside the encoded tables below, so the build
 * tree itself carries no old branding.
 *
 * usage: RebrandJar <jar-in> <jar-out>
 */
public final class RebrandJar {
    private static final String CLASS_TABLE =
            "eHl6L2RhaWtpcmFpL3x4eXovbnl4d2FyZS8KY29tL2xlZ2l0L3NpbGVudGF1cmEvfHh5ei9ueXh3YXJlL3NpbGVudGF1cmEv";
    private static final String TEXT_TABLE =
            "Y29tLmxlZ2l0LnNpbGVudGF1cmF8eHl6Lm55eHdhcmUuc2lsZW50YXVyYQpjb20vbGVnaXQvc2lsZW50YXVyYXx4eXovbnl4d2FyZS9zaWxlbnRhdXJhCmRhaWtpcmFpfG55eHdhcmUKUmF2ZW5Db21tYW5kfE55eHdhcmVDb21tYW5kClJhdmVuRWRpdHxOeXh3YXJlRWRpdApyYXZlblVzZXJ8bnl4d2FyZVVzZXIKUmF2ZW5OYXRpdmV8Tnl4d2FyZU5hdGl2ZQpSYXZlbnxOeXh3YXJlCnJhdmVufG55eHdhcmUKUkFWRU58TllYV0FSRQpWYXBlU3R5bGV8Tnl4d2FyZQpWYXBlfE55eHdhcmUKdmFwZXxueXh3YXJlClZBUEV8TllYV0FSRQpydm5ffG55eF8=";

    private static final String CAPE_PREFIX =
            new String(Base64.getDecoder().decode("cnZuXw=="),
                    StandardCharsets.UTF_8);

    private static final String[] TEXT_EXTENSIONS = {
            ".json", ".info", ".txt", ".mf", ".properties", ".cfg", ".toml",
            ".xml", ".html", ".lang", ".csv", ".yml", ".yaml", ".md"
    };

    private static final String[][] CLASS_MAP = pairs(CLASS_TABLE);
    private static final String[][] TEXT_MAP = pairs(TEXT_TABLE);

    private static String[][] pairs(String encoded) {
        String blob = new String(Base64.getDecoder().decode(encoded),
                StandardCharsets.UTF_8);
        List<String[]> out = new ArrayList<String[]>();
        for (String line : blob.split("\n")) {
            int bar = line.indexOf('|');
            if (bar <= 0) {
                continue;
            }
            out.add(new String[]{line.substring(0, bar), line.substring(bar + 1)});
        }
        return out.toArray(new String[out.size()][]);
    }

    private static String brand(String value) {
        String out = value;
        for (String[] pair : TEXT_MAP) {
            out = out.replace(pair[0], pair[1]);
        }
        return out;
    }

    private static String mapName(String internalName) {
        for (String[] pair : CLASS_MAP) {
            if (internalName.startsWith(pair[0])) {
                return pair[1] + internalName.substring(pair[0].length());
            }
        }
        return internalName;
    }

    private static String mapEntryName(String name) {
        String out = name;
        for (String[] pair : CLASS_MAP) {
            if (out.startsWith(pair[0])) {
                out = pair[1] + out.substring(pair[0].length());
                break;
            }
        }
        return out.replace(CAPE_PREFIX, "nyx_");
    }

    private static boolean isText(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String extension : TEXT_EXTENSIONS) {
            if (lower.endsWith(extension)) {
                return true;
            }
        }
        return false;
    }

    private static final class BrandRemapper extends Remapper {
        @Override
        public String map(String internalName) {
            return mapName(internalName);
        }

        @Override
        public String mapFieldName(String owner, String name, String descriptor) {
            return brand(name);
        }

        @Override
        public String mapMethodName(String owner, String name, String descriptor) {
            return brand(name);
        }

        @Override
        public Object mapValue(Object value) {
            if (value instanceof String) {
                return brand((String) value);
            }
            return super.mapValue(value);
        }
    }

    private static byte[] remapClass(byte[] data) {
        ClassReader reader = new ClassReader(data);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassRemapper(writer, new BrandRemapper()), 0);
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
        if (args.length < 2) {
            System.err.println("usage: RebrandJar <jar-in> <jar-out>");
            System.exit(2);
        }
        File source = new File(args[0]);
        File target = new File(args[1]);
        int classes = 0;
        int resources = 0;
        ZipFile zip = new ZipFile(source);
        ZipOutputStream out = new ZipOutputStream(new FileOutputStream(target));
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory()) {
                    ZipEntry copy = new ZipEntry(mapEntryName(name));
                    out.putNextEntry(copy);
                    out.closeEntry();
                    continue;
                }
                byte[] data = readAll(zip.getInputStream(entry));
                String outName = mapEntryName(name);
                if (name.endsWith(".class") && !name.startsWith("org/")) {
                    data = remapClass(data);
                    classes++;
                } else if (isText(name)) {
                    data = brand(new String(data, StandardCharsets.UTF_8))
                            .getBytes(StandardCharsets.UTF_8);
                    resources++;
                }
                ZipEntry copy = new ZipEntry(outName);
                copy.setTime(entry.getTime());
                out.putNextEntry(copy);
                out.write(data);
                out.closeEntry();
            }
        } finally {
            out.close();
            zip.close();
        }
        System.out.println("rebrand: " + classes + " classes, " + resources
                + " text entries -> " + target);
    }
}
