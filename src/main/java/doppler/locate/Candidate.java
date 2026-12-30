package doppler.locate;

import doppler.geo.GeoPoint;

/**
 * A place beside one flight where one tone could have been heard.
 *
 * @param tone   index of the tone
 * @param east   position in the leg's frame, in metres, as is north
 * @param clock  Unix time at which the audio would have begun
 * @param misfit pitch difference as a fraction
 */
record Candidate(FlightLeg leg, int tone, double east, double north, GeoPoint place, double clock, double misfit) {}
