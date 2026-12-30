package doppler.flight;

import java.util.List;

/**
 * One aircraft's reports for a day.
 *
 * @param hex      the 24-bit address it transmits, in hexadecimal
 * @param typeCode ICAO type such as DH8C, or empty when unknown
 */
public record Aircraft(String hex, String typeCode, List<AircraftFix> fixes) {
    private static final String ID_SEPARATOR = "/";

    /** Names the aircraft's flights as "hex/type". */
    public String flightId() {
        return hex + ID_SEPARATOR + typeCode;
    }

    /** The type code within a flight's name. May be empty. */
    public static String typeCodeOf(String flightId) {
        return flightId.substring(flightId.indexOf(ID_SEPARATOR) + 1);
    }
}
