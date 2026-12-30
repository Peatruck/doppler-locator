package doppler.locate;

import doppler.flight.AircraftFix;
import doppler.flight.FlightPath;
import doppler.flight.FlightTrack;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import java.util.ArrayList;
import java.util.List;

/**
 * Ten minutes of one flight, with its own flat frame so that directions stay accurate.
 *
 * @param from  Unix time at which the leg starts. The path itself goes on for a while at both ends
 * @param west  western limit of the leg's fixes in its frame, in metres. The other limits are alike
 */
record FlightLeg(String flight, LocalFrame frame, FlightPath path, double from, double to,
                 double west, double south, double east, double north) {
    /** Aircraft higher than this many metres are too faint to hear clearly. */
    static final double MAX_ALTITUDE = 5000;

    private static final double LEG_SECONDS = 600;
    /** Seconds by which the path extends beyond both ends, to cover long tones and the sound's travel time. */
    private static final double PATH_MARGIN = 420;
    /** Furthest that an aircraft is considered from a listener, in metres. */
    private static final double HEARING_RANGE = 9000;

    /** Splits the part of a flight between two times, leaving out legs flown too high to hear. */
    static List<FlightLeg> split(FlightTrack flight, double from, double to) {
        List<FlightLeg> legs = new ArrayList<>();
        double end = Math.min(to, flight.endTime());
        for (double start = Math.max(from, flight.startTime()); start < end; start += LEG_SECONDS) {
            FlightLeg leg = create(flight, start, end);
            if (leg != null) {
                legs.add(leg);
            }
        }
        return legs;
    }

    private static FlightLeg create(FlightTrack flight, double start, double flightEnd) {
        double legEnd = start + LEG_SECONDS;
        List<AircraftFix> pathFixes = flight.fixesBetween(start - PATH_MARGIN, legEnd + PATH_MARGIN);
        List<AircraftFix> audibleFixes = pathFixes.stream()
            .filter(fix -> fix.time() >= start && fix.time() <= legEnd && fix.altitude() < MAX_ALTITUDE).toList();
        if (pathFixes.size() < 2 || audibleFixes.isEmpty()) {
            return null;
        }
        AircraftFix middle = audibleFixes.get(audibleFixes.size() / 2);
        LocalFrame frame = new LocalFrame(middle.latitude(), middle.longitude());
        List<EnuPoint> points = audibleFixes.stream().map(fix -> frame.toEnu(fix.latitude(), fix.longitude(), 0))
            .toList();
        return new FlightLeg(flight.id(), frame, new FlightPath(new FlightTrack(flight.id(), pathFixes), frame),
            start, Math.min(flightEnd, legEnd),
            points.stream().mapToDouble(EnuPoint::east).min().orElseThrow(),
            points.stream().mapToDouble(EnuPoint::north).min().orElseThrow(),
            points.stream().mapToDouble(EnuPoint::east).max().orElseThrow(),
            points.stream().mapToDouble(EnuPoint::north).max().orElseThrow());
    }

    /** Whether the aircraft could have been heard at a place at some moment between two times. */
    boolean mayBeHeard(GeoPoint place, double after, double before) {
        if (to < after || from > before) {
            return false;
        }
        EnuPoint point = frame.toEnu(place, 0);
        return point.east() > west - HEARING_RANGE && point.east() < east + HEARING_RANGE
            && point.north() > south - HEARING_RANGE && point.north() < north + HEARING_RANGE;
    }
}
