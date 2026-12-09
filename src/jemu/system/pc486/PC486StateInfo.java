package jemu.system.pc486;

public final class PC486StateInfo {

    private PC486StateInfo() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.err.println("Usage: PC486StateInfo <state-file>");
            return;
        }
        PC486SaveState.loadFromFile(args[0]).printDebugSummary();
    }
}
