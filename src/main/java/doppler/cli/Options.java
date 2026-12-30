package doppler.cli;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Options given as "--name value" pairs. */
final class Options {
    private final Map<String, String> values = new HashMap<>();

    /** Reads the arguments that follow the first few, and checks that every option is known. */
    Options(String[] arguments, int skipped, String... knownNames) {
        Set<String> known = Set.of(knownNames);
        List<String> pairs = Arrays.asList(arguments).subList(skipped, arguments.length);
        for (int i = 0; i < pairs.size(); i += 2) {
            String name = pairs.get(i);
            if (!known.contains(name) || i + 1 == pairs.size()) {
                throw new IllegalArgumentException("Bad option " + name + "\n" + Usage.TEXT);
            }
            values.put(name, pairs.get(i + 1));
        }
    }

    Options require(String... names) {
        for (String name : names) {
            if (!has(name)) {
                throw new IllegalArgumentException("Missing " + name + "\n" + Usage.TEXT);
            }
        }
        return this;
    }

    boolean has(String name) {
        return values.containsKey(name);
    }

    String text(String name) {
        return values.get(name);
    }

    Path path(String name) {
        return Path.of(values.get(name));
    }

    double number(String name, double defaultValue) {
        return has(name) ? Double.parseDouble(values.get(name)) : defaultValue;
    }
}
