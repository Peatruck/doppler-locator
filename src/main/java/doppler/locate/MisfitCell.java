package doppler.locate;

import doppler.geo.GeoPoint;

/** How well the best place's flights would explain the sound at the centre of one square of the close-up map. */
public record MisfitCell(GeoPoint centre, double misfit) {
    /** Side of each square, in metres. */
    public static final double SIZE = 250;
}
