package net.minecraft.util.datafix;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import com.mojang.datafixers.DSL;
import com.mojang.datafixers.DataFix;
import com.mojang.datafixers.DataFixer;
import com.mojang.datafixers.DataFixerBuilder;
import com.mojang.datafixers.TypeRewriteRule;
import com.mojang.datafixers.schemas.Schema;
import com.mojang.datafixers.types.templates.TypeTemplate;
import net.minecraft.SharedConstants;
import net.minecraft.util.filefix.FileFixerUpper;

/**
 * Vanilla's {@code DataFixers} as Minecraft 26.3 has it, building the fixers as the class loads,
 * with Mojang's real DataFixerUpper. Instead of every schema since 2013 it registers two, at data
 * versions 4000 and 5000 with a fix that changes nothing between them, and a file fix at 4800,
 * and counts how often it's built.
 */
public class DataFixers {
    private static final BiFunction<Integer, Schema, Schema> SAME = Schema::new;
    private static final BiFunction<Integer, Schema, Schema> SAME_NAMESPACED = Schema::new;
    private static final DataFixerBuilder.Result DATA_FIXER;
    private static final FileFixerUpper FILE_FIXER;
    public static final int BLENDING_VERSION = 4295;

    static {
        int version = SharedConstants.getCurrentVersion().dataVersion().version();
        DataFixerBuilder builder = new DataFixerBuilder(version);
        FileFixerUpper.Builder fileBuilder = new FileFixerUpper.Builder(version);
        addFixers(builder, fileBuilder);
        DATA_FIXER = builder.build();
        FILE_FIXER = fileBuilder.build(DATA_FIXER);
    }

    private DataFixers() {
    }

    public static DataFixer getDataFixer() {
        return DATA_FIXER.fixer();
    }

    public static FileFixerUpper getFileFixer() {
        return FILE_FIXER;
    }

    public static CompletableFuture<?> optimize(Set<DSL.TypeReference> types) {
        if (types.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return DATA_FIXER.optimize(types, Runnable::run);
    }

    private static void addFixers(DataFixerBuilder builder, FileFixerUpper.Builder fileBuilder) {
        System.setProperty("fake.dataFixers.builds", Integer.toString(Integer.getInteger("fake.dataFixers.builds", 0) + 1));
        builder.addSchema(4000, FakeSchema::new);
        Schema current = builder.addSchema(5000, FakeSchema::new);
        // DataFixerUpper can't work out upgrades without a fix, and vanilla has thousands
        builder.addFixer(new DataFix(current, false) {
            @Override
            protected TypeRewriteRule makeRule() {
                return TypeRewriteRule.nop();
            }
        });
        fileBuilder.addFixer(4800);
    }

    /**
     * A schema with one type, "fake", which keeps whatever data it's given. It's recursive, as
     * some of vanilla's always are, because DataFixerUpper can't build a schema without one.
     */
    static final class FakeSchema extends Schema {
        FakeSchema(int versionKey, Schema parent) {
            super(versionKey, parent);
        }

        @Override
        public void registerTypes(Schema schema, Map<String, Supplier<TypeTemplate>> entityTypes, Map<String, Supplier<TypeTemplate>> blockEntityTypes) {
            schema.registerType(true, () -> "fake", DSL::remainder);
        }

        @Override
        public Map<String, Supplier<TypeTemplate>> registerEntities(Schema schema) {
            return new HashMap<>();
        }

        @Override
        public Map<String, Supplier<TypeTemplate>> registerBlockEntities(Schema schema) {
            return new HashMap<>();
        }
    }
}
