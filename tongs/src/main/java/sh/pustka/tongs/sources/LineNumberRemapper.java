package sh.pustka.tongs.sources;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.Locale;
import java.util.function.IntUnaryOperator;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Makes a copy of a Minecraft jar whose line numbers match the decompiled sources, so a debugger
 * stopped in Minecraft's code shows the right line of them.
 *
 * <p>Only the numbers in each method's {@code LineNumberTable} change. They're rewritten in place,
 * since a new number takes the same two bytes, so everything else in each class stays exactly as
 * Mojang compiled it and nothing has to be reassembled. Mojang's signature files are left out of
 * the copy, since its classes no longer match them.
 */
public final class LineNumberRemapper {

    private LineNumberRemapper() {
    }

    /** Copies the jar with every class's line numbers mapped and the signatures left out. */
    public static void remapJar(Path input, Path output, LineMap lines) throws IOException {
        Files.createDirectories(output.getParent());
        Path temp = Files.createTempFile(output.getParent(), output.getFileName().toString(), ".part");
        try {
            try (ZipFile in = new ZipFile(input.toFile()); ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(temp))) {
                for (Enumeration<? extends ZipEntry> entries = in.entries(); entries.hasMoreElements(); ) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (isSignature(name)) {
                        continue;
                    }
                    ZipEntry copy = new ZipEntry(name);
                    copy.setTime(entry.getTime());
                    out.putNextEntry(copy);
                    if (!entry.isDirectory()) {
                        try (InputStream stream = in.getInputStream(entry)) {
                            if (name.equals("META-INF/MANIFEST.MF")) {
                                writeUnsignedManifest(stream, out);
                            } else if (name.endsWith(".class") && !name.startsWith("META-INF/")) {
                                String className = name.substring(0, name.length() - ".class".length());
                                out.write(remapClass(stream.readAllBytes(), line -> lines.map(className, line)));
                            } else {
                                stream.transferTo(out);
                            }
                        }
                    }
                    out.closeEntry();
                }
            }
            Files.move(temp, output, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** A signature file, which only makes sense for the jar exactly as Mojang signed it. */
    static boolean isSignature(String name) {
        if (!name.startsWith("META-INF/") || name.indexOf('/', "META-INF/".length()) >= 0) {
            return false;
        }
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC")
                || upper.startsWith("META-INF/SIG-");
    }

    /** The manifest's main attributes, without the per-file digests the signature covers. */
    private static void writeUnsignedManifest(InputStream in, OutputStream out) throws IOException {
        Manifest manifest = new Manifest(in);
        manifest.getEntries().clear();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        manifest.write(bytes);
        out.write(bytes.toByteArray());
    }

    /**
     * The class with each line number replaced by {@code map}'s answer for it, or the same array
     * if no number changed.
     */
    public static byte[] remapClass(byte[] bytes, IntUnaryOperator map) {
        ClassReader reader = new ClassReader(bytes);
        return reader.remapLines(map);
    }

    /** Just enough of the class file format to find every LineNumberTable. */
    private static final class ClassReader {
        private final byte[] bytes;
        private byte[] result;
        private int position;
        private int codeIndex = -1;
        private int lineNumberTableIndex = -1;

        ClassReader(byte[] bytes) {
            this.bytes = bytes;
        }

        byte[] remapLines(IntUnaryOperator map) {
            if (u4() != 0xCAFEBABE) {
                throw new IllegalArgumentException("Not a class file");
            }
            position += 4; // minor and major version
            readConstantPool();
            position += 6; // access flags, this class, superclass
            // Each count is read into a local first: "position += u2()" would add to the position from
            // before the read, losing the two bytes the read itself moved past
            int interfaces = u2();
            position += 2 * interfaces;
            for (int fields = u2(); fields > 0; fields--) {
                position += 6;
                skipAttributes();
            }
            if (codeIndex < 0 || lineNumberTableIndex < 0) {
                return bytes; // no code with line numbers
            }
            for (int methods = u2(); methods > 0; methods--) {
                position += 6;
                for (int attributes = u2(); attributes > 0; attributes--) {
                    int name = u2();
                    int length = u4();
                    int end = position + length;
                    if (name == codeIndex) {
                        remapCode(map);
                    }
                    position = end;
                }
            }
            return result != null ? result : bytes;
        }

        private void remapCode(IntUnaryOperator map) {
            position += 4; // max stack and max locals
            int codeLength = u4();
            position += codeLength;
            int exceptionHandlers = u2();
            position += 8 * exceptionHandlers;
            for (int attributes = u2(); attributes > 0; attributes--) {
                int name = u2();
                int length = u4();
                int end = position + length;
                if (name == lineNumberTableIndex) {
                    for (int entries = u2(); entries > 0; entries--) {
                        position += 2; // start pc
                        int line = u2();
                        int mapped = map.applyAsInt(line);
                        if (mapped != line) {
                            if (mapped < 0 || mapped > 0xFFFF) {
                                throw new IllegalArgumentException("Line " + mapped + " doesn't fit a class file");
                            }
                            if (result == null) {
                                result = bytes.clone();
                            }
                            result[position - 2] = (byte) (mapped >>> 8);
                            result[position - 1] = (byte) mapped;
                        }
                    }
                }
                position = end;
            }
        }

        private void readConstantPool() {
            int count = u2();
            for (int index = 1; index < count; index++) {
                int tag = bytes[position++] & 0xFF;
                switch (tag) {
                    case 1 -> { // Utf8
                        int length = u2();
                        if (length == 4 && matches("Code")) {
                            codeIndex = index;
                        } else if (length == 15 && matches("LineNumberTable")) {
                            lineNumberTableIndex = index;
                        }
                        position += length;
                    }
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> position += 4;
                    case 5, 6 -> {
                        position += 8;
                        index++; // longs and doubles take two slots
                    }
                    case 7, 8, 16, 19, 20 -> position += 2;
                    case 15 -> position += 3;
                    default -> throw new IllegalArgumentException("Unknown constant pool tag " + tag + " at " + (position - 1));
                }
            }
        }

        private boolean matches(String ascii) {
            byte[] expected = ascii.getBytes(StandardCharsets.US_ASCII);
            for (int i = 0; i < expected.length; i++) {
                if (bytes[position + i] != expected[i]) {
                    return false;
                }
            }
            return true;
        }

        private void skipAttributes() {
            for (int attributes = u2(); attributes > 0; attributes--) {
                position += 2;
                int length = u4();
                position += length;
            }
        }

        private int u2() {
            int value = ((bytes[position] & 0xFF) << 8) | (bytes[position + 1] & 0xFF);
            position += 2;
            return value;
        }

        private int u4() {
            int value = ((bytes[position] & 0xFF) << 24) | ((bytes[position + 1] & 0xFF) << 16)
                    | ((bytes[position + 2] & 0xFF) << 8) | (bytes[position + 3] & 0xFF);
            position += 4;
            return value;
        }
    }
}
