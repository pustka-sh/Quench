package sh.pustka.quench.launch;

import java.lang.instrument.Instrumentation;

/**
 * Quench's jar as a Java agent, for hot reload in development: Tongs' dev runs start the game with
 * {@code -javaagent} pointing at Quench, which hands Quench the JVM's class redefinition. It does
 * nothing else, and normal play never loads it.
 */
public final class DevAgent {

    private DevAgent() {
    }

    public static void premain(String arguments, Instrumentation instrumentation) {
        HotReload.agent(instrumentation);
    }

    public static void agentmain(String arguments, Instrumentation instrumentation) {
        HotReload.agent(instrumentation);
    }
}
