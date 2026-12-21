package io.github.galaxyvn.bt04;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Doc tham so don gian: tham so vi tri va --ten giaTri / --co (boolean). */
final class Cli {

    final List<String> positional = new ArrayList<>();
    private final Map<String, String> options = new HashMap<>();
    private final Set<String> flags;

    Cli(String[] args, String... booleanFlags) {
        this.flags = new HashSet<>(Arrays.asList(booleanFlags));
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) {
                positional.add(a);
                continue;
            }
            String key = a.substring(2);
            if (flags.contains(key)) {
                options.put(key, "true");
            } else if (i + 1 < args.length) {
                options.put(key, args[++i]);
            } else {
                throw new IllegalArgumentException("Thieu gia tri cho --" + key);
            }
        }
    }

    String get(String key, String def) {
        return options.getOrDefault(key, def);
    }

    int getInt(String key, int def) {
        return Integer.parseInt(get(key, String.valueOf(def)));
    }

    long getLong(String key, long def) {
        return Long.parseLong(get(key, String.valueOf(def)));
    }

    double getDouble(String key, double def) {
        return Double.parseDouble(get(key, String.valueOf(def)));
    }

    boolean has(String key) {
        return options.containsKey(key);
    }
}
