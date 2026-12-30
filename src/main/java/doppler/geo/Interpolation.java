package doppler.geo;

/** Interpolation between the cells of a height grid whose rows run in one direction and columns in the other. */
public final class Interpolation {
    private Interpolation() {}

    /**
     * Value inside a square of four neighbouring cells.
     *
     * @param columnFraction how far across from the first column to the next, from 0 to 1
     * @param rowFraction    how far along from the first row to the next, from 0 to 1
     */
    public static double bilinear(double firstRowLeft, double firstRowRight, double nextRowLeft, double nextRowRight,
                                  double columnFraction, double rowFraction) {
        return (1 - rowFraction) * ((1 - columnFraction) * firstRowLeft + columnFraction * firstRowRight)
            + rowFraction * ((1 - columnFraction) * nextRowLeft + columnFraction * nextRowRight);
    }
}
