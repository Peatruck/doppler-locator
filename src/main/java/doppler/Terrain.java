package doppler;

import java.io.*;
import java.nio.file.*;
import java.util.*;

interface Terrain {
    double elevation(double lat, double lon);

    /**
     * Estimated extra loss in dB where ground blocks the straight path (Maekawa's single-edge formula).
     * Capped, because sound also bends and scatters over ridges.
     */
    static double blockingDb(Terrain t, double lat, double lon, double h, double lat2, double lon2, double h2,
                             double groundDistance) {
        double worst = 0;
        int n = (int) Math.max(4, Math.min(60, groundDistance / 100));
        for (int i = 1; i < n; i++) {
            double s = (double) i / n;
            double over = t.elevation(lat + s * (lat2 - lat), lon + s * (lon2 - lon)) - (h + s * (h2 - h));
            if (over > 0) {
                double d1 = s * groundDistance, d2 = groundDistance - d1;
                worst = Math.max(worst, over * over / 2 * (1 / d1 + 1 / d2));
            }
        }
        return worst == 0 ? 0 : Math.min(25, 10 * Math.log10(3 + 20 * 2 * worst / 3.4)); // wavelength at 100 Hz
    }

    /** Esri ASCII grid in WGS84 degrees. OS Terrain 50 uses British National Grid: reproject it first. */
    static Terrain readAsc(Path file) throws IOException {
        try (BufferedReader r = Files.newBufferedReader(file)) {
            StreamTokenizer in = new StreamTokenizer(r);
            in.resetSyntax();
            in.wordChars(33, 126);
            in.whitespaceChars(0, 32);
            Map<String, Double> head = new HashMap<>();
            in.nextToken();
            while (in.ttype == StreamTokenizer.TT_WORD && Character.isLetter(in.sval.charAt(0))) {
                String key = in.sval.toLowerCase(Locale.ROOT);
                in.nextToken();
                head.put(key, Double.valueOf(in.sval));
                in.nextToken();
            }
            for (String k : List.of("ncols", "nrows", "cellsize"))
                if (!head.containsKey(k)) throw new IOException("DEM header lacks " + k);
            int nc = head.get("ncols").intValue(), nr = head.get("nrows").intValue();
            double cs = head.get("cellsize"), nd = head.getOrDefault("nodata_value", -9999.0);
            boolean centre = head.containsKey("xllcenter");
            Double xll = head.get(centre ? "xllcenter" : "xllcorner"), yll = head.get(centre ? "yllcenter" : "yllcorner");
            if (xll == null || yll == null) throw new IOException("DEM header lacks its lower-left corner");
            double west = xll + (centre ? 0 : cs / 2), south = yll + (centre ? 0 : cs / 2);
            if (Math.abs(west) > 180 || Math.abs(south) > 90)
                throw new IOException("DEM is not in latitude/longitude degrees; reproject it to WGS84");
            float[] z = new float[Math.multiplyExact(nc, nr)];
            for (int i = 0; i < z.length; i++) {
                if (in.ttype != StreamTokenizer.TT_WORD) throw new IOException("DEM ends early");
                double v = Double.parseDouble(in.sval);
                z[i] = v == nd ? Float.NaN : (float) v;
                in.nextToken();
            }
            return (lat, lon) -> {
                double x = (lon - west) / cs, y = nr - 1 - (lat - south) / cs;
                if (!(x >= 0 && y >= 0 && x <= nc - 1 && y <= nr - 1)) return Double.NaN;
                int i = Math.min((int) x, nc - 2), j = Math.min((int) y, nr - 2), k = j * nc + i;
                double a = x - i, b = y - j;
                return (1 - b) * ((1 - a) * z[k] + a * z[k + 1]) + b * ((1 - a) * z[k + nc] + a * z[k + nc + 1]);
            };
        }
    }
}