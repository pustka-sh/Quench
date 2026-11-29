package sh.pustka.quench.installer;

/** Where an install says what it's doing: the console, or the installer's window. */
interface Log {
    void info(String line);

    /** Lines to standard output. */
    Log CONSOLE = new Log() {
        @Override
        public void info(String line) {
            System.out.println(line);
        }
    };
}
