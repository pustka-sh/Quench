package sh.pustka.tongs.sources;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.LineNumber;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.pustka.tongs.worker.TestCompiler;

class LineNumberRemapperTest {
    @TempDir
    static Path temp;
    static byte[] lines;
    static byte[] nested;

    @BeforeAll
    static void compile() throws IOException {
        Path out = TestCompiler.compile(Files.createDirectory(temp.resolve("classes")), List.of(), Map.of("demo.Lines", """
                package demo;
                public class Lines {
                    private static final long BIG = 1L << 40;
                    private static final double HALF = 0.5;
                    public int answer() {
                        int a = 40;
                        return a + 2;
                    }
                    public static class Nested {
                        public String hello() {
                            return "hi";
                        }
                    }
                }
                """));
        lines = Files.readAllBytes(out.resolve("demo/Lines.class"));
        nested = Files.readAllBytes(out.resolve("demo/Lines$Nested.class"));
    }

    /** Every line number in a class, method by method, as the JDK reads them. */
    private static Map<String, List<Integer>> lineNumbers(byte[] bytes) {
        Map<String, List<Integer>> lines = new LinkedHashMap<>();
        for (MethodModel method : ClassFile.of().parse(bytes).methods()) {
            List<Integer> numbers = new ArrayList<>();
            method.code().map(CodeModel::elementList).orElse(List.of()).forEach(element -> {
                if (element instanceof LineNumber number) {
                    numbers.add(number.line());
                }
            });
            lines.put(method.methodName().stringValue(), numbers);
        }
        return lines;
    }

    @Test
    void rewritesEveryLineNumberAndNothingElse() throws ReflectiveOperationException {
        byte[] remapped = LineNumberRemapper.remapClass(lines, line -> line + 1000);

        Map<String, List<Integer>> before = lineNumbers(lines);
        Map<String, List<Integer>> after = lineNumbers(remapped);
        assertEquals(before.keySet(), after.keySet());
        before.forEach((method, numbers) -> assertEquals(numbers.stream().map(n -> n + 1000).toList(), after.get(method), method));
        assertEquals(lines.length, remapped.length);
        int changed = 0;
        for (int i = 0; i < lines.length; i++) {
            changed += lines[i] != remapped[i] ? 1 : 0;
        }
        assertTrue(changed <= 2 * before.values().stream().mapToInt(List::size).sum(), "only line numbers' bytes change");

        // The class still verifies and runs
        Class<?> type = new ClassLoader(null) {
            Class<?> define() {
                return defineClass("demo.Lines", remapped, 0, remapped.length);
            }
        }.define();
        assertEquals(42, type.getMethod("answer").invoke(type.getConstructor().newInstance()));
    }

    @Test
    void unchangedClassesAreReturnedAsTheyAre() {
        assertSame(lines, LineNumberRemapper.remapClass(lines, line -> line));
    }

    @Test
    void copiesAJarWithMappedLinesAndWithoutSignatures() throws IOException {
        Path jar = temp.resolve("signed.jar");
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Main-Class", "demo.Lines");
        manifest.getEntries().computeIfAbsent("demo/Lines.class", name -> new Attributes()).putValue("SHA-256-Digest", "abc=");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            put(out, "META-INF/MANIFEST.MF", manifestBytes(manifest));
            put(out, "META-INF/MOJANGCS.SF", "signature".getBytes(StandardCharsets.UTF_8));
            put(out, "META-INF/MOJANGCS.RSA", new byte[]{1, 2, 3});
            put(out, "META-INF/LICENSE", "keep me".getBytes(StandardCharsets.UTF_8));
            put(out, "demo/Lines.class", lines);
            put(out, "demo/Lines$Nested.class", nested);
            put(out, "version.json", "{\"id\": \"26.3\"}".getBytes(StandardCharsets.UTF_8));
        }
        int nestedLine = lineNumbers(nested).get("hello").get(0);
        LineMap map = LineMap.of(Map.of("demo/Lines", new int[]{nestedLine, 77}));

        Path copy = temp.resolve("out/linemapped.jar");
        LineNumberRemapper.remapJar(jar, copy, map);

        try (JarFile result = new JarFile(copy.toFile())) {
            assertNull(result.getEntry("META-INF/MOJANGCS.SF"));
            assertNull(result.getEntry("META-INF/MOJANGCS.RSA"));
            assertArrayEquals("keep me".getBytes(StandardCharsets.UTF_8), read(result, "META-INF/LICENSE"));
            assertArrayEquals("{\"id\": \"26.3\"}".getBytes(StandardCharsets.UTF_8), read(result, "version.json"));
            Manifest copied = result.getManifest();
            assertEquals("demo.Lines", copied.getMainAttributes().getValue("Main-Class"));
            assertTrue(copied.getEntries().isEmpty(), "no per-file digests left");
            // The nested class uses its top-level class's map
            assertEquals(List.of(77), lineNumbers(read(result, "demo/Lines$Nested.class")).get("hello"));
            assertFalse(result.getEntry("demo/Lines.class").isDirectory());
        }
    }

    @Test
    void recognizesSignatureFiles() {
        for (String name : List.of("META-INF/MOJANGCS.SF", "META-INF/X.RSA", "META-INF/a.dsa", "META-INF/K.EC", "META-INF/SIG-FOO")) {
            assertTrue(LineNumberRemapper.isSignature(name), name);
        }
        for (String name : List.of("META-INF/MANIFEST.MF", "META-INF/services/x.SF", "SF", "assets/x.RSA")) {
            assertFalse(LineNumberRemapper.isSignature(name), name);
        }
    }

    private static void put(ZipOutputStream out, String name, byte[] bytes) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(bytes);
        out.closeEntry();
    }

    private static byte[] manifestBytes(Manifest manifest) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        manifest.write(bytes);
        return bytes.toByteArray();
    }

    private static byte[] read(ZipFile zip, String name) throws IOException {
        try (var in = zip.getInputStream(zip.getEntry(name))) {
            return in.readAllBytes();
        }
    }
}
