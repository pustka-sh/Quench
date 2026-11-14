package sh.pustka.tongs.worker;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.LineNumber;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import sh.pustka.tongs.sources.LineMap;

class DecompilerTest {

    /** Each line number in a method, in code order. */
    private static List<Integer> lineNumbers(byte[] bytes, String methodName) {
        List<Integer> numbers = new ArrayList<>();
        for (MethodModel method : ClassFile.of().parse(bytes).methods()) {
            if (method.methodName().stringValue().equals(methodName)) {
                method.code().map(CodeModel::elementList).orElse(List.of()).forEach(element -> {
                    if (element instanceof LineNumber number) {
                        numbers.add(number.line());
                    }
                });
            }
        }
        return numbers;
    }

    private static byte[] read(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        assertNotNull(entry, name);
        try (InputStream in = zip.getInputStream(entry)) {
            return in.readAllBytes();
        }
    }

    @Test
    void decompiledLinesMatchTheRenumberedJar(@TempDir Path temp) throws IOException {
        // Blank lines and comments, so the compiled line numbers can't match the decompiled ones by chance
        Path classes = TestCompiler.compile(Files.createDirectory(temp.resolve("classes")), List.of(), Map.of("demo.Game", """
                package demo;


                /** A stand-in for Minecraft. */
                public class Game {

                    // Lots of room between statements

                    public int answer() {

                        int a = 40;


                        return a + 2;
                    }

                    public static class Nested {

                        public String hello() {


                            return "hi there";
                        }
                    }
                }
                """));
        Path jar = temp.resolve("game.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (String name : List.of("demo/Game.class", "demo/Game$Nested.class")) {
                out.putNextEntry(new ZipEntry(name));
                out.write(Files.readAllBytes(classes.resolve(name)));
                out.closeEntry();
            }
            out.putNextEntry(new ZipEntry("version.json"));
            out.write("{}".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }

        JsonObject request = new JsonObject();
        request.addProperty("jar", jar.toString());
        request.add("libraries", new JsonArray());
        request.addProperty("sources", temp.resolve("repo/game-sources.jar").toString());
        JsonArray copies = new JsonArray();
        copies.add(temp.resolve("repo/original-sources.jar").toString());
        request.add("copies", copies);
        request.addProperty("lineMap", temp.resolve("cache/linemap.txt").toString());
        request.addProperty("lineMappedJar", temp.resolve("repo/game-linemapped.jar").toString());
        request.addProperty("log", temp.resolve("cache/vineflower.log").toString());
        request.addProperty("threads", 2);
        JsonObject result = JsonParser.parseString(Decompiler.run(request.toString())).getAsJsonObject();

        assertEquals(1, result.get("classes").getAsInt(), result::toString);
        assertEquals(0, result.get("errors").getAsInt(), result::toString);
        assertEquals(1, LineMap.read(temp.resolve("cache/linemap.txt")).classCount());
        assertArrayEquals(Files.readAllBytes(temp.resolve("repo/game-sources.jar")), Files.readAllBytes(temp.resolve("repo/original-sources.jar")));

        List<String> source;
        try (ZipFile sources = new ZipFile(temp.resolve("repo/game-sources.jar").toFile())) {
            source = new String(read(sources, "demo/Game.java"), StandardCharsets.UTF_8).lines().toList();
            assertEquals(1, sources.size(), "one source file, holding the nested class too");
        }
        List<Integer> answer;
        try (ZipFile mapped = new ZipFile(temp.resolve("repo/game-linemapped.jar").toFile())) {
            answer = lineNumbers(read(mapped, "demo/Game.class"), "answer");
            List<Integer> hello = lineNumbers(read(mapped, "demo/Game$Nested.class"), "hello");
            assertEquals(2, answer.size(), answer::toString);
            assertTrue(source.get(answer.get(0) - 1).contains("40"), () -> "line " + answer.get(0) + " of\n" + String.join("\n", source));
            assertTrue(source.get(answer.get(1) - 1).contains("+ 2"), () -> "line " + answer.get(1) + " of\n" + String.join("\n", source));
            assertTrue(source.get(hello.get(0) - 1).contains("\"hi there\""), () -> "line " + hello.get(0) + " of\n" + String.join("\n", source));
            assertArrayEquals("{}".getBytes(StandardCharsets.UTF_8), read(mapped, "version.json"));
        }
        // The compiled line numbers were different, so the jar really was renumbered
        try (ZipFile original = new ZipFile(jar.toFile())) {
            assertFalse(lineNumbers(read(original, "demo/Game.class"), "answer").equals(answer));
        }
    }
}
