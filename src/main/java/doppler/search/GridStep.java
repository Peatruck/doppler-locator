package doppler.search;

import java.util.List;

/** A move to a neighbouring point of a square grid. */
public record GridStep(int east, int north) {
    /** The eight points around the current one, row by row from the south-west. */
    public static final List<GridStep> NEIGHBOURS = List.of(
        new GridStep(-1, -1), new GridStep(0, -1), new GridStep(1, -1),
        new GridStep(-1, 0), new GridStep(1, 0),
        new GridStep(-1, 1), new GridStep(0, 1), new GridStep(1, 1));
}
