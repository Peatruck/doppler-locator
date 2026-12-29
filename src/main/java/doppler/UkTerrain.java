package doppler;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import java.util.zip.*;
import javax.imageio.ImageIO;

/** Ground heights for the whole UK at about 180 m, from the public Terrain Tiles on AWS. Downloaded once, then cached. */
final class UkTerrain implements Terrain {
    private static final int Z = 9, X0 = 244, Y0 = 145, NX = 15, NY = 30, W = NX * 256, H = NY * 256;
    private final short[] z;

    private UkTerrain(short[] z) { this.z = z; }

    static UkTerrain load(Path cache) throws IOException {
        short[] z = new short[W * H];
        if (Files.exists(cache)) {
            try (var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(cache)), 1 << 20))) {
                for (int i = 0; i < z.length; i++) z[i] = in.readShort();
            }
            return new UkTerrain(z);
        }
        System.out.println("Fetching UK ground heights (first run only)...");
        try {
            IntStream.range(0, NX * NY).parallel().forEach(t -> {
                int tx = t % NX, ty = t / NX;
                BufferedImage g = tile(X0 + tx, Y0 + ty);
                for (int y = 0; y < 256; y++)
                    for (int x = 0; x < 256; x++) {
                        int c = g.getRGB(x, y);
                        double v = (c >> 16 & 255) * 256 + (c >> 8 & 255) + (c & 255) / 256.0 - 32768;
                        z[(ty * 256 + y) * W + tx * 256 + x] = (short) Math.max(-9999, Math.min(9999, Math.round(v)));
                    }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        repair(z);
        Files.createDirectories(cache.toAbsolutePath().getParent());
        Path tmp = cache.resolveSibling(cache.getFileName() + ".tmp");
        try (var out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp)), 1 << 20))) {
            for (short v : z) out.writeShort(v);
        }
        Files.move(tmp, cache, StandardCopyOption.REPLACE_EXISTING);
        return new UkTerrain(z);
    }

    private static BufferedImage tile(int x, int y) {
        String url = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/" + Z + "/" + x + "/" + y + ".png";
        for (int tries = 0; ; tries++) {
            try (InputStream in = URI.create(url).toURL().openStream()) {
                BufferedImage g = ImageIO.read(in);
                if (g != null) return g;
                throw new IOException("unreadable tile " + url);
            } catch (IOException e) {
                if (tries == 3) throw new UncheckedIOException(e);
            }
        }
    }

    /** The source has a few corrupt pixels: replace any that differ wildly from the cells around them. */
    private static void repair(short[] z) {
        short[] a = z.clone();
        for (int y = 1; y < H - 1; y++)
            for (int x = 1; x < W - 1; x++) {
                int i = y * W + x;
                short[] n = {a[i - 1], a[i + 1], a[i - W], a[i + W], a[i - W - 1], a[i - W + 1], a[i + W - 1], a[i + W + 1]};
                Arrays.sort(n);
                int mid = (n[3] + n[4]) / 2;
                if (Math.abs(a[i] - mid) > 250) z[i] = (short) mid;
            }
    }

    static double px(double lon) { return ((lon + 180) / 360 * (1 << Z) - X0) * 256 - 0.5; }

    static double py(double lat) {
        double s = Math.sin(Math.toRadians(lat));
        return ((0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * (1 << Z) - Y0) * 256 - 0.5;
    }

    /** Height of the ground in metres, or 0 over the sea. NaN outside the UK area. */
    @Override public double elevation(double lat, double lon) {
        double x = px(lon), y = py(lat);
        if (!(x >= 0 && y >= 0 && x < W - 1 && y < H - 1)) return Double.NaN;
        int i = (int) x, j = (int) y, k = j * W + i;
        double a = x - i, b = y - j;
        return Math.max(0, (1 - b) * ((1 - a) * z[k] + a * z[k + 1]) + b * ((1 - a) * z[k + W] + a * z[k + W + 1]));
    }

    boolean sea(double lat, double lon) {
        int x = (int) Math.round(px(lon)), y = (int) Math.round(py(lat));
        return x < 0 || y < 0 || x >= W || y >= H || z[y * W + x] < -3;
    }

    /** Pale relief map of the pixel area, scaled to the given width. */
    BufferedImage map(double x0, double y0, double x1, double y1, int width) {
        int height = (int) Math.round(width * (y1 - y0) / (x1 - x0));
        double step = (x1 - x0) / width;
        BufferedImage g = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int v = 0; v < height; v++)
            for (int u = 0; u < width; u++) {
                double x = x0 + (u + 0.5) * step, y = y0 + (v + 0.5) * step;
                double h = at(x, y), slope = at(x + Math.max(1, step), y + Math.max(1, step)) - h;
                int c;
                if (h < -3) c = 0xe9eff5;
                else {
                    int s = (int) Math.max(188, Math.min(246, 226 - slope * (step > 1 ? 0.16 : 0.5)));
                    c = s << 16 | s << 8 | Math.max(0, s - 5);
                }
                g.setRGB(u, v, c);
            }
        return g;
    }

    private double at(double x, double y) {
        x = Math.max(0, Math.min(W - 1.01, x));
        y = Math.max(0, Math.min(H - 1.01, y));
        int i = (int) x, j = (int) y, k = j * W + i;
        double a = x - i, b = y - j;
        return (1 - b) * ((1 - a) * z[k] + a * z[k + 1]) + b * ((1 - a) * z[k + W] + a * z[k + W + 1]);
    }
}