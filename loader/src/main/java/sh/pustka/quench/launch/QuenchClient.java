package sh.pustka.quench.launch;

/** Client launch entry: replaces {@code net.minecraft.client.main.Main} as the main class. */
public final class QuenchClient {
    private QuenchClient() {
    }

    public static void main(String[] args) throws Throwable {
        Launch.main("client", "net.minecraft.client.main.Main", GamePatches.client(), args);
    }
}
