package app.c2link.monitor;

import java.util.Locale;

final class MeterDiscovery {
    // FFF0 alone is a hint, never proof of the model.
    static int rank(String name, boolean service, boolean remembered) {
        if (remembered) return 3;
        String n = name == null ? "" : name.trim().toUpperCase(Locale.ROOT);
        if (n.startsWith("ALIENTEK ")) n = n.substring(9).trim();
        if (n.equals("C2") || n.startsWith("C2 ") || n.startsWith("C2-")
                || n.equals("C2PRO") || n.startsWith("C2PRO ")) return 2;
        return service ? 1 : 0;
    }
}
