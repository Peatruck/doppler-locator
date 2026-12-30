package doppler.locate;

import doppler.geo.GeoPoint;
import java.util.List;

/**
 * A place where the recording may have been made.
 *
 * @param start          Unix time of the first sample
 * @param misfit         typical pitch difference over all tones, as a fraction
 * @param evidence       logarithm of how likely the sound is at this place, compared with the others
 * @param tones          how each tone is explained, in the order they were heard
 * @param silentAircraft low flights that passed nearby and should have been heard, but match no tone
 */
public record Place(GeoPoint point, double start, double misfit, double evidence, List<HeardTone> tones,
                    int silentAircraft) {}
