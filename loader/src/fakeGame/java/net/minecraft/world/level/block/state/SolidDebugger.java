package net.minecraft.world.level.block.state;

/** Like vanilla's, without the debug dump: runs the loop that builds every block state's cache. */
public class SolidDebugger {
    public static void runAndDump(Runnable task) {
        task.run();
    }
}
