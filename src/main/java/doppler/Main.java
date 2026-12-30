package doppler;

import doppler.cli.FindCommand;
import doppler.cli.ImportCommand;
import doppler.cli.LocateCommand;
import doppler.cli.SearchCommand;
import doppler.cli.Usage;
import doppler.simulation.AccuracyExperiment;
import java.io.IOException;

/** Starts the program and chooses the command to run. */
public final class Main {
    private Main() {}

    public static void main(String[] arguments) {
        try {
            run(arguments);
        } catch (IllegalArgumentException | IOException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void run(String[] arguments) throws IOException {
        String command = arguments.length > 0 ? arguments[0] : "";
        boolean hasArgument = arguments.length > 1;
        switch (command) {
            case "find" -> {
                if (hasArgument) {
                    FindCommand.run(arguments);
                } else {
                    System.out.println(Usage.TEXT);
                }
            }
            case "locate" -> LocateCommand.run(arguments);
            case "import" -> ImportCommand.run(arguments);
            case "search" -> SearchCommand.run(arguments);
            case "simulate" ->
                AccuracyExperiment.run(
                    hasArgument ? Integer.parseInt(arguments[1]) : AccuracyExperiment.DEFAULT_TRIALS);
            default -> System.out.println(Usage.TEXT);
        }
    }
}
