package doppler.locate;

import doppler.geo.GeoPoint;
import java.util.List;

/**
 * What the chosen flight should have sounded like.
 *
 * @param tone   index of the tone it explains
 * @param pitch  predicted pitch in Hz, once per second of the tone
 * @param track  the flight's path while it was heard
 */
public record ExplainedTone(int tone, String flight, double[] pitch, List<GeoPoint> track) {}
