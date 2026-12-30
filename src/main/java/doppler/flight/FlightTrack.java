package doppler.flight;

import java.util.List;
import java.util.TreeMap;

/** One aircraft's position reports in time order. */
public final class FlightTrack {
    private final String id;
    private final List<AircraftFix> fixes;

    /** Fixes may be given in any order. Where two share a time, the later one in the list is kept. */
    public FlightTrack(String id, List<AircraftFix> fixes) {
        this.id = id;
        TreeMap<Double, AircraftFix> byTime = new TreeMap<>();
        for (AircraftFix fix : fixes) {
            byTime.put(fix.time(), fix);
        }
        this.fixes = List.copyOf(byTime.values());
        if (this.fixes.size() < 2) {
            throw new IllegalArgumentException("Flight " + id + " needs two or more fixes");
        }
    }

    public String id() {
        return id;
    }

    public List<AircraftFix> fixes() {
        return fixes;
    }

    public double startTime() {
        return fixes.get(0).time();
    }

    public double endTime() {
        return fixes.get(fixes.size() - 1).time();
    }

    public List<AircraftFix> fixesBetween(double from, double to) {
        return fixes.stream().filter(fix -> fix.time() >= from && fix.time() <= to).toList();
    }
}
