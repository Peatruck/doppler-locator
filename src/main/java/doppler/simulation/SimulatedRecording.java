package doppler.simulation;

import doppler.acoustics.DopplerModel;
import doppler.flight.FlightTrack;
import doppler.geo.GeoPoint;
import doppler.geo.Terrain;
import java.util.List;

/**
 * A recording with a known answer.
 *
 * @param actualFlight    the exact path of the aircraft that was heard
 * @param reportedFlights that flight and any others, with the errors that real position reports have
 * @param doppler         the actual air, which the matcher is not told about
 * @param claimedStart    Unix time at which the recording is said to start, which is wrong by the scenario's time error
 */
public record SimulatedRecording(FlightTrack actualFlight, List<FlightTrack> reportedFlights, Terrain terrain,
                                 float[] samples, DopplerModel doppler, double claimedStart, GeoPoint listener) {}
