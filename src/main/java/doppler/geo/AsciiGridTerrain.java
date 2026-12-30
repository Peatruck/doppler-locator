package doppler.geo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StreamTokenizer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Ground heights from an Esri ASCII grid in WGS84 degrees.
 * OS Terrain 50 uses the British National Grid, so it must be reprojected first.
 */
public final class AsciiGridTerrain implements Terrain {
    private static final double DEFAULT_NO_DATA_VALUE = -9999.0;
    private static final int FIRST_PRINTABLE_CHARACTER = 33;
    private static final int LAST_PRINTABLE_CHARACTER = 126;
    private static final int LAST_BLANK_CHARACTER = 32;

    private final int columns;
    private final int rows;
    private final double cellSize;
    /** Longitude of the centres of the first column. */
    private final double westCentre;
    /** Latitude of the centres of the last row. */
    private final double southCentre;
    /** Row by row from the north-west corner. NaN where unknown. */
    private final float[] heights;

    private AsciiGridTerrain(int columns, int rows, double cellSize, double westCentre, double southCentre,
        float[] heights) {
        this.columns = columns;
        this.rows = rows;
        this.cellSize = cellSize;
        this.westCentre = westCentre;
        this.southCentre = southCentre;
        this.heights = heights;
    }

    public static AsciiGridTerrain read(Path file) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            StreamTokenizer tokens = new StreamTokenizer(reader);
            tokens.resetSyntax();
            tokens.wordChars(FIRST_PRINTABLE_CHARACTER, LAST_PRINTABLE_CHARACTER);
            tokens.whitespaceChars(0, LAST_BLANK_CHARACTER);
            tokens.nextToken();

            Map<String, Double> header = readHeader(tokens);
            int columns = header.get("ncols").intValue();
            int rows = header.get("nrows").intValue();
            double cellSize = header.get("cellsize");
            double noDataValue = header.getOrDefault("nodata_value", DEFAULT_NO_DATA_VALUE);

            boolean givesCellCentre = header.containsKey("xllcenter");
            Double lowerLeftX = header.get(givesCellCentre ? "xllcenter" : "xllcorner");
            Double lowerLeftY = header.get(givesCellCentre ? "yllcenter" : "yllcorner");
            if (lowerLeftX == null || lowerLeftY == null) {
                throw new IOException("DEM header lacks its lower-left corner");
            }
            double toCentre = givesCellCentre ? 0 : cellSize / 2;
            double westCentre = lowerLeftX + toCentre;
            double southCentre = lowerLeftY + toCentre;
            if (Math.abs(westCentre) > 180 || Math.abs(southCentre) > 90) {
                throw new IOException("DEM is not in latitude/longitude degrees; reproject it to WGS84");
            }
            float[] heights = readHeights(tokens, Math.multiplyExact(columns, rows), noDataValue);
            return new AsciiGridTerrain(columns, rows, cellSize, westCentre, southCentre, heights);
        }
    }

    /** Reads name and value pairs, leaving the tokenizer on the first height. */
    private static Map<String, Double> readHeader(StreamTokenizer tokens) throws IOException {
        Map<String, Double> header = new HashMap<>();
        while (tokens.ttype == StreamTokenizer.TT_WORD && Character.isLetter(tokens.sval.charAt(0))) {
            String name = tokens.sval.toLowerCase(Locale.ROOT);
            tokens.nextToken();
            header.put(name, Double.valueOf(tokens.sval));
            tokens.nextToken();
        }
        for (String required : List.of("ncols", "nrows", "cellsize")) {
            if (!header.containsKey(required)) {
                throw new IOException("DEM header lacks " + required);
            }
        }
        return header;
    }

    private static float[] readHeights(StreamTokenizer tokens, int count, double noDataValue) throws IOException {
        float[] heights = new float[count];
        for (int i = 0; i < count; i++) {
            if (tokens.ttype != StreamTokenizer.TT_WORD) {
                throw new IOException("DEM ends early");
            }
            double height = Double.parseDouble(tokens.sval);
            heights[i] = height == noDataValue ? Float.NaN : (float) height;
            tokens.nextToken();
        }
        return heights;
    }

    @Override
    public double elevation(double latitude, double longitude) {
        double x = (longitude - westCentre) / cellSize;
        double y = rows - 1 - (latitude - southCentre) / cellSize;
        if (!(x >= 0 && y >= 0 && x <= columns - 1 && y <= rows - 1)) {
            return Double.NaN;
        }
        int column = Math.min((int) x, columns - 2);
        int row = Math.min((int) y, rows - 2);
        int cell = row * columns + column;
        return Interpolation.bilinear(heights[cell], heights[cell + 1],
            heights[cell + columns], heights[cell + columns + 1],
            x - column, y - row);
    }
}
