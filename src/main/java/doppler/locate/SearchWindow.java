package doppler.locate;

/** The Unix times between which a recording started. Both are NaN when nothing is known. */
public record SearchWindow(double from, double to) {
    public static final SearchWindow UNKNOWN = new SearchWindow(Double.NaN, Double.NaN);

    public boolean isKnown() {
        return !Double.isNaN(from);
    }

    public double length() {
        return to - from;
    }

    /** Whether any of the window falls between two times. An unknown window could fall anywhere. */
    boolean overlaps(double start, double end) {
        return !isKnown() || start < to && end > from;
    }

    /** The part of the window between two times. */
    SearchWindow within(double start, double end) {
        return isKnown() ? new SearchWindow(Math.max(from, start), Math.min(to, end)) : new SearchWindow(start, end);
    }
}
