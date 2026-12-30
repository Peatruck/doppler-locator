package doppler.simulation;

import doppler.geo.Interpolation;
import doppler.geo.Terrain;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Invents rolling hills by adding together waves of different lengths and directions. */
final class LandscapeSimulator {
    private static final double FLAT_LAND_HEIGHT = 60;
    private static final double MEAN_HILL_HEIGHT = 150;
    private static final int WAVES = 14;
    /** Wavelengths run from the shortest, in metres, to this many times as long. */
    private static final double SHORTEST_WAVELENGTH = 1500;
    private static final double WAVELENGTH_SPREAD = 6;
    /** Longer waves are higher. A wave of this length in metres has the relief asked for. */
    private static final double TYPICAL_WAVELENGTH = 9000;
    /** Metres between stored heights, as in real elevation data. */
    private static final double CELL_SIZE = 100;

    /** One wave: phase change per degree of longitude and latitude, starting phase, and height in metres. */
    private record Wave(double perDegreeEast, double perDegreeNorth, double phase, double amplitude) {
        static Wave random(double relief, Random random) {
            double wavelength = SHORTEST_WAVELENGTH * Math.pow(WAVELENGTH_SPREAD, random.nextDouble());
            double direction = 2 * Math.PI * random.nextDouble();
            return new Wave(
                2 * Math.PI / wavelength * Math.cos(direction) * Simulator.METRES_PER_DEGREE_LONGITUDE,
                2 * Math.PI / wavelength * Math.sin(direction) * Simulator.METRES_PER_DEGREE_LATITUDE,
                2 * Math.PI * random.nextDouble(),
                relief * Math.sqrt(wavelength / TYPICAL_WAVELENGTH) * Math.sqrt(2.0 / WAVES));
        }

        double height(double degreesNorth, double degreesEast) {
            return amplitude * Math.sin(perDegreeEast * degreesEast + perDegreeNorth * degreesNorth + phase);
        }
    }

    private LandscapeSimulator() {}

    /**
     * Creates a landscape around the simulation's centre, storing heights out to a distance in metres from it on each
     * side.
     */
    static Terrain create(double relief, Random random, double reach) {
        if (relief == 0) {
            return (latitude, longitude) -> FLAT_LAND_HEIGHT;
        }
        List<Wave> waves = new ArrayList<>();
        for (int i = 0; i < WAVES; i++) {
            waves.add(Wave.random(relief, random));
        }
        return storedInCells(sumOf(waves), reach);
    }

    private static Terrain sumOf(List<Wave> waves) {
        return (latitude, longitude) -> {
            double height = MEAN_HILL_HEIGHT;
            for (Wave wave : waves) {
                height += wave.height(latitude - Simulator.CENTRE.latitude(), longitude - Simulator.CENTRE.longitude());
            }
            return Math.max(0, height);
        };
    }

    /** Heights on a grid with interpolation between, as real elevation data would be. Exact outside the square. */
    private static Terrain storedInCells(Terrain exact, double reach) {
        double centreLatitude = Simulator.CENTRE.latitude();
        double centreLongitude = Simulator.CENTRE.longitude();
        int side = (int) (2 * reach / CELL_SIZE) + 1;
        double middle = (side - 1) / 2.0;
        double latitudeStep = CELL_SIZE / Simulator.METRES_PER_DEGREE_LATITUDE;
        double longitudeStep = CELL_SIZE / Simulator.METRES_PER_DEGREE_LONGITUDE;
        float[] heights = new float[side * side];
        for (int row = 0; row < side; row++) {
            for (int column = 0; column < side; column++) {
                heights[row * side + column] = (float) exact.elevation(
                    centreLatitude + (row - middle) * latitudeStep,
                    centreLongitude + (column - middle) * longitudeStep);
            }
        }
        return (latitude, longitude) -> {
            double x = (longitude - centreLongitude) / longitudeStep + middle;
            double y = (latitude - centreLatitude) / latitudeStep + middle;
            if (!(x >= 0 && y >= 0 && x < side - 1 && y < side - 1)) {
                return exact.elevation(latitude, longitude);
            }
            int column = (int) x;
            int row = (int) y;
            int cell = row * side + column;
            return Interpolation.bilinear(heights[cell], heights[cell + 1],
                heights[cell + side], heights[cell + side + 1],
                x - column, y - row);
        };
    }
}
