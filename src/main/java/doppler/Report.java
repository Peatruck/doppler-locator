package doppler;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.*;
import javax.imageio.ImageIO;

/** Writes the findings as one self-contained web page with maps. */
final class Report {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss 'UTC'", Locale.UK).withZone(ZoneOffset.UTC);
    private static final double MAP_WIDTH = 460, ZOOM_WIDTH = 460;

    static String category(Finder.Result r) {
        int n = r.scan().passes();
        return (n == 0 ? "No Doppler passes" : n == 1 ? "1 Doppler pass" : n + " Doppler passes") + ", mains hum "
            + (r.hum().audible() ? "audible" : "not audible");
    }

    static String headline(Finder.Result r) {
        return switch (r.verdict()) {
            case STRONG -> String.format(Locale.ROOT, "Best match: %.5f, %.5f", r.places().get(0).lat(), r.places().get(0).lon());
            case SEVERAL -> "Not certain: no place is clearly ahead";
            case NONE -> "No known flight explains this sound";
            case NOT_SEARCHED -> humTimed(r) ? "Recorded " + time(r.humMatches().get(0).start() - r.humFrom()) + ", place unknown" : "This recording could not be placed";
        };
    }

    static String detail(Finder.Result r) {
        return switch (r.verdict()) {
            case STRONG -> "Recording began about " + time(r.places().get(0).start()) + ". One place fits clearly better than every other tried.";
            case SEVERAL -> String.format(Locale.ROOT, "The leading place is %.5f, %.5f, starting about %s, but it may be a coincidence. A closer time or a longer clip would settle it.",
                r.places().get(0).lat(), r.places().get(0).lon(), time(r.places().get(0).start()));
            case NONE -> "The aircraft may not have been broadcasting its position, or the recording may be from another time. The places below are only the least bad, so do not rely on them.";
            case NOT_SEARCHED -> String.join(" ", r.notes());
        };
    }

    static String summary(Finder.Result r) {
        StringBuilder s = new StringBuilder(category(r)).append('\n').append(headline(r)).append('\n').append(detail(r));
        if (humTimed(r)) s.append("\nMains hum puts the start at ").append(time(r.humMatches().get(0).start() - r.humFrom()));
        if (r.verdict() != Finder.Verdict.NOT_SEARCHED) for (String n : r.notes()) s.append('\n').append(n);
        for (var p : r.places().stream().limit(3).toList())
            s.append(String.format(Locale.ROOT, "%n  %.5f, %.5f  misfit %.2f%%  start %s  %s", p.lat(), p.lon(), 100 * p.misfit(), time(p.start()), flights(p)));
        return s.toString();
    }

    private static boolean humTimed(Finder.Result r) { return !r.humMatches().isEmpty() && r.humMatches().get(0).clear(); }

    private static String time(double unix) { return CLOCK.format(Instant.ofEpochSecond(Math.round(unix))); }

    private static String flights(Locator.Place p) {
        return p.heard().stream().map(Locator.Heard::flight).filter(Objects::nonNull).distinct()
            .map(f -> f.endsWith("/") ? f + "unknown type" : f).collect(Collectors.joining(", "));
    }

    static void write(Path file, Finder.Result r, UkTerrain land) throws IOException {
        StringBuilder j = new StringBuilder("{");
        double x0 = UkTerrain.px(-8.2), x1 = UkTerrain.px(1.8), y0 = UkTerrain.py(60.9), y1 = UkTerrain.py(49.8);
        double k = MAP_WIDTH / (x1 - x0);
        j.append("\"uk\":{\"w\":").append(MAP_WIDTH).append(",\"h\":").append(n((y1 - y0) * k)).append(",\"img\":\"")
            .append(image(land.map(x0, y0, x1, y1, 920), "jpg")).append("\",\"grid\":").append(nationalGrid(x0, y0, k)).append(",\"cells\":[");
        // One square per 20 km, coloured by the best place inside it.
        Map<Long, Locator.Place> cells = new LinkedHashMap<>();
        double size = 20_000 / 111_250.0;
        for (var p : r.places()) cells.merge((long) Math.floor(p.lat() / size) << 32 | (long) Math.floor(p.lon() / size / 1.75) & 0xffffffffL, p, (a, b) -> a.misfit() <= b.misfit() ? a : b);
        String sep = "";
        for (var c : cells.entrySet()) {
            double la = (c.getKey() >> 32) * size, lo = (int) (long) c.getKey() * size * 1.75;
            double cx = (UkTerrain.px(lo) - x0) * k, cy = (UkTerrain.py(la + size) - y0) * k;
            j.append(sep).append('[').append(n(cx)).append(',').append(n(cy)).append(',').append(n((UkTerrain.px(lo + size * 1.75) - x0) * k - cx)).append(',')
                .append(n((UkTerrain.py(la) - y0) * k - cy)).append(',').append(n(100 * c.getValue().misfit())).append(',')
                .append(text(String.format(Locale.ROOT, "%.4f, %.4f", c.getValue().lat(), c.getValue().lon()))).append(',').append(text(flights(c.getValue()))).append(']');
            sep = ",";
        }
        j.append("]");
        if (!r.places().isEmpty()) {
            var p = r.places().get(0);
            j.append(",\"best\":[").append(n((UkTerrain.px(p.lon()) - x0) * k)).append(',').append(n((UkTerrain.py(p.lat()) - y0) * k)).append(']');
        }
        j.append('}');
        if (!r.places().isEmpty() && !r.cells().isEmpty()) zoom(j, r, land);
        spectrogram(j, r);
        hum(j, r);
        j.append('}');

        StringBuilder rows = new StringBuilder();
        int i = 0;
        for (var p : r.places().stream().limit(10).toList())
            rows.append(String.format(Locale.ROOT, "<tr><td>%d</td><td>%.5f, %.5f</td><td>%s</td><td>%.2f%%</td><td>%d of %d</td><td>%d</td><td>%s</td></tr>", ++i, p.lat(), p.lon(),
                time(p.start()), 100 * p.misfit(), p.heard().stream().filter(h -> h.flight() != null).count(), p.heard().size(), p.silent(), html(flights(p))));
        int n = r.scan().passes();
        String best = r.places().isEmpty() ? "–" : String.format(Locale.ROOT, "%.2f%%", 100 * r.places().get(0).misfit());
        String[][] tiles = {
            {"Doppler passes heard", String.valueOf(n), n == 0 ? "No aircraft went by" : n == 1 ? "A known time helps" : "Enough without hum"},
            {"Mains hum", r.hum().audible() ? "Audible" : "Not audible", !r.hum().audible() ? "Cannot time the clip" : humTimed(r) ? "Matched to the grid" : "No clear match in time"},
            {"Likely cuts", String.valueOf(r.scan().cuts().size()), r.scan().cuts().isEmpty() ? "Sounds continuous" : "At " + r.scan().cuts().stream().map(c -> Math.round(c) + " s").collect(Collectors.joining(", "))},
            {"Misfit of best place", best, "Under " + n(100 * Finder.SURE) + "% is a good fit"}};
        StringBuilder t = new StringBuilder();
        for (String[] q : tiles) t.append("<div class=tile><div class=k>").append(q[0]).append("</div><div class=v>").append(html(q[1])).append("</div><div class=s>").append(html(q[2])).append("</div></div>");
        String status = switch (r.verdict()) { case STRONG -> "good|✓|Strong match"; case SEVERAL -> "warn|!|Ambiguous"; default -> "bad|×|Not placed"; };
        String[] st = status.split("\\|");
        String notes = r.verdict() == Finder.Verdict.NOT_SEARCHED ? "" : r.notes().stream().map(q -> "<p class=sub>" + html(q) + "</p>").collect(Collectors.joining());
        String searched = r.verdict() == Finder.Verdict.NOT_SEARCHED ? "" : "Searched " + String.format(Locale.UK, "%,d", r.points()) + " points beside UK flights"
            + (Double.isNaN(r.from()) ? ", all days held." : ", for starts from " + time(r.from()) + " to " + time(r.to()) + ".");
        String page = PAGE.replace("@FILE@", html(r.file().getFileName().toString())).replace("@CLASS@", st[0]).replace("@ICON@", st[1]).replace("@STATUS@", st[2])
            .replace("@HEAD@", html(headline(r))).replace("@DETAIL@", html(detail(r))).replace("@NOTES@", notes).replace("@TILES@", t).replace("@ROWS@", rows)
            .replace("@SEARCHED@", html(searched)).replace("@CATEGORY@", html(category(r))).replace("@DATA@", j.toString().replace("</", "<\\/"));
        Files.writeString(file, page);
    }

    private static void zoom(StringBuilder j, Finder.Result r, UkTerrain land) throws IOException {
        var p = r.places().get(0);
        double cx = UkTerrain.px(p.lon()), cy = UkTerrain.py(p.lat());
        double perKm = (UkTerrain.py(p.lat()) - UkTerrain.py(p.lat() + 0.1)) / 11.125, half = 5 * perKm, x0 = cx - half, y0 = cy - half, k = ZOOM_WIDTH / (2 * half);
        j.append(",\"zoom\":{\"w\":").append(ZOOM_WIDTH).append(",\"h\":").append(ZOOM_WIDTH).append(",\"km\":").append(n(perKm * k)).append(",\"img\":\"")
            .append(image(land.map(x0, y0, cx + half, cy + half, 920), "jpg")).append("\",\"size\":").append(n(0.25 * perKm * k)).append(",\"cells\":[");
        String sep = "";
        for (double[] c : r.cells()) {
            if (c[2] > 0.0125) continue;
            j.append(sep).append('[').append(n((UkTerrain.px(c[1]) - x0) * k)).append(',').append(n((UkTerrain.py(c[0]) - y0) * k)).append(',').append(n(100 * c[2])).append(']');
            sep = ",";
        }
        j.append("],\"tracks\":[");
        sep = "";
        for (var e : r.explained()) {
            j.append(sep).append("{\"f\":").append(text(e.flight())).append(",\"p\":[");
            String s2 = "";
            for (double[] q : e.track()) { j.append(s2).append('[').append(n((UkTerrain.px(q[1]) - x0) * k)).append(',').append(n((UkTerrain.py(q[0]) - y0) * k)).append(']'); s2 = ","; }
            j.append("]}");
            sep = ",";
        }
        j.append("]}");
    }

    private static void spectrogram(StringBuilder j, Finder.Result r) throws IOException {
        Spectrum s = r.spectrum();
        double lo = 45, hi = 180;
        int b0 = (int) (Math.log(lo / Spectrum.LOW) / Spectrum.LOG_STEP), rows = (int) (Math.log(hi / lo) / Spectrum.LOG_STEP), group = Math.max(1, s.frames / 1200);
        int cols = s.frames / group, high = rows / 2;
        BufferedImage g = new BufferedImage(cols, high, BufferedImage.TYPE_INT_ARGB);
        for (int c = 0; c < cols; c++)
            for (int y = 0; y < high; y++) {
                float v = 0;
                for (int q = 0; q < group; q++) for (int d = 0; d < 2; d++) v += s.s[(c * group + q) * Spectrum.BINS + b0 + 2 * y + d];
                g.setRGB(c, high - 1 - y, (int) Math.max(0, Math.min(230, v / (2 * group) * 42)) << 24 | 0x777777);
            }
        j.append(",\"spec\":{\"lo\":").append(n(lo)).append(",\"hi\":").append(n(hi)).append(",\"t0\":").append(n(s.firstFrame)).append(",\"t1\":").append(n(s.firstFrame + cols * group * Spectrum.HOP))
            .append(",\"end\":").append(n(r.scan().seconds())).append(",\"img\":\"").append(image(g, "png")).append("\",\"cuts\":").append(r.scan().cuts().stream().map(Report::n).toList())
            .append(",\"heard\":[").append(r.scan().tones().stream().map(t -> "{\"t\":" + n(t.start()) + ",\"y\":" + numbers(Arrays.stream(t.curve()).map(Math::exp)) + "}").collect(Collectors.joining(",")))
            .append("],\"pred\":[").append(r.explained().stream().map(e -> "{\"t\":" + n(r.scan().tones().get(e.tone()).start()) + ",\"f\":" + text(e.flight()) + ",\"y\":" + numbers(Arrays.stream(e.hz())) + "}").collect(Collectors.joining(",")))
            .append("]}");
    }

    private static void hum(StringBuilder j, Finder.Result r) {
        if (!r.hum().audible() || r.grid() == null || !humTimed(r)) return;
        double off = r.humMatches().get(0).offset();
        j.append(",\"hum\":{\"t0\":").append(n(r.humFrom() + Hum.WIN / 2.0)).append(",\"heard\":").append(numbers4(Arrays.stream(r.hum().hz()).map(v -> v - off)))
            .append(",\"grid\":").append(numbers4(IntStream.range(0, r.grid().length).mapToDouble(i -> r.grid()[i]))).append(",\"when\":").append(text(time(r.humMatches().get(0).start() - r.humFrom())))
            .append(",\"rms\":").append(String.format(Locale.ROOT, "%.4f", r.humMatches().get(0).rms())).append(",\"next\":").append(String.format(Locale.ROOT, "%.4f", r.humMatches().get(0).nextRms())).append('}');
    }

    /** 100 km squares of the National Grid. The datum shift of about 100 m is ignored: it is invisible at this scale. */
    private static String nationalGrid(double x0, double y0, double k) {
        List<String> lines = new ArrayList<>();
        for (int e = 0; e <= 7; e++) lines.add(gridLine(e, 0, e, 12, x0, y0, k));
        for (int n = 0; n <= 12; n++) lines.add(gridLine(0, n, 7, n, x0, y0, k));
        List<String> names = new ArrayList<>();
        for (int e = 0; e < 7; e++)
            for (int n = 0; n < 12; n++) {
                int l1 = 19 - n - (19 - n) % 5 + (e + 10) / 5, l2 = (19 - n) * 5 % 25 + e % 5;
                char a = (char) ('A' + l1 + (l1 > 7 ? 1 : 0)), b = (char) ('A' + l2 + (l2 > 7 ? 1 : 0));
                double[] c = latLon(e * 1e5 + 9000, n * 1e5 + 82000);
                names.add("[" + n((UkTerrain.px(c[1]) - x0) * k) + "," + n((UkTerrain.py(c[0]) - y0) * k) + ",\"" + a + b + "\"]");
            }
        return "{\"lines\":[" + String.join(",", lines) + "],\"names\":[" + String.join(",", names) + "]}";
    }

    private static String gridLine(int e0, int n0, int e1, int n1, double x0, double y0, double k) {
        return IntStream.rangeClosed(0, 24).mapToObj(i -> {
            double[] c = latLon((e0 + (e1 - e0) * i / 24.0) * 1e5, (n0 + (n1 - n0) * i / 24.0) * 1e5);
            return "[" + n((UkTerrain.px(c[1]) - x0) * k) + "," + n((UkTerrain.py(c[0]) - y0) * k) + "]";
        }).collect(Collectors.joining(",", "[", "]"));
    }

    /** National Grid metres to latitude and longitude on the Airy ellipsoid. */
    static double[] latLon(double east, double north) {
        double a = 6377563.396, b = 6356256.909, f0 = 0.9996012717, p0 = Math.toRadians(49), e2 = 1 - b * b / (a * a), n = (a - b) / (a + b), p = p0, m = 0;
        do {
            p += (north + 100000 - m) / (a * f0);
            double d = p - p0, s = p + p0;
            m = b * f0 * ((1 + n + 1.25 * n * n * (1 + n)) * d - (3 * n + 3 * n * n + 21 / 8.0 * n * n * n) * Math.sin(d) * Math.cos(s)
                + 15 / 8.0 * n * n * (1 + n) * Math.sin(2 * d) * Math.cos(2 * s) - 35 / 24.0 * n * n * n * Math.sin(3 * d) * Math.cos(3 * s));
        } while (Math.abs(north + 100000 - m) > 0.001);
        double q = 1 - e2 * Math.pow(Math.sin(p), 2), nu = a * f0 / Math.sqrt(q), rho = a * f0 * (1 - e2) / Math.pow(q, 1.5), eta = nu / rho - 1;
        double t = Math.tan(p), t2 = t * t, t4 = t2 * t2, sec = 1 / Math.cos(p), d = east - 400000;
        double lat = p - t / (2 * rho * nu) * d * d + t / (24 * rho * nu * nu * nu) * (5 + 3 * t2 + eta - 9 * t2 * eta) * Math.pow(d, 4)
            - t / (720 * rho * Math.pow(nu, 5)) * (61 + 90 * t2 + 45 * t4) * Math.pow(d, 6);
        double lon = Math.toRadians(-2) + sec / nu * d - sec / (6 * nu * nu * nu) * (nu / rho + 2 * t2) * d * d * d
            + sec / (120 * Math.pow(nu, 5)) * (5 + 28 * t2 + 24 * t4) * Math.pow(d, 5) - sec / (5040 * Math.pow(nu, 7)) * (61 + 662 * t2 + 1320 * t4 + 720 * t4 * t2) * Math.pow(d, 7);
        return new double[] {Math.toDegrees(lat), Math.toDegrees(lon)};
    }

    private static String image(BufferedImage g, String type) throws IOException {
        var out = new ByteArrayOutputStream();
        if (!ImageIO.write(g, type, out)) throw new IOException("Cannot write " + type);
        return "data:image/" + (type.equals("jpg") ? "jpeg" : type) + ";base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static String n(double v) { return Double.isNaN(v) ? "null" : String.format(Locale.ROOT, "%.2f", v).replaceAll("\\.?0+$", ""); }

    private static String numbers(DoubleStream s) { return s.mapToObj(Report::n).collect(Collectors.joining(",", "[", "]")); }

    private static String numbers4(DoubleStream s) {
        return s.mapToObj(v -> Double.isNaN(v) ? "null" : String.format(Locale.ROOT, "%.4f", v)).collect(Collectors.joining(",", "[", "]"));
    }

    private static String text(String s) { return "\"" + html(s).replace("\\", "\\\\") + "\""; }

    private static String html(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    private static final String PAGE = """
        <!DOCTYPE html>
        <html lang="en-GB"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>@FILE@</title>
        <style>
        :root{color-scheme:light dark;--page:#f9f9f9;--surface:#ffffff;--ink:#191919;--soft:#666666;--grid:#e7e7e7;--axis:#c2c2c2;--one:#257de0;--two:#f47230;--three:#00b894;--good:#0aac23;--warn:#fbb315;--bad:#dc3c3d;--relief:none}
        @media(prefers-color-scheme:dark){:root{--page:#0b0b0b;--surface:#191919;--ink:#efefef;--soft:#9c9c9c;--grid:#333333;--axis:#555555;--one:#338ced;--two:#e76624;--three:#00a888;--relief:invert(1) hue-rotate(180deg)}}
        *{box-sizing:border-box}body{margin:0;background:var(--page);color:var(--ink);font:15px/1.5 system-ui,sans-serif}
        main{max-width:1040px;margin:0 auto;padding:28px 20px 60px}h1{font-size:26px;line-height:1.25;margin:6px 0}h2{font-size:17px;margin:0 0 2px}
        p{margin:4px 0}.sub{color:var(--soft)}.badge{display:inline-flex;gap:8px;align-items:center;font-weight:600}.badge i{font-style:normal;width:22px;height:22px;border-radius:50%;display:grid;place-items:center;color:#fff}
        .good i{background:var(--good)}.warn i{background:var(--warn);color:#191919}.bad i{background:var(--bad)}
        .tiles{display:grid;grid-template-columns:repeat(auto-fit,minmax(200px,1fr));gap:12px;margin:20px 0}.tile,section{background:var(--surface);border:1px solid var(--grid);border-radius:10px;padding:14px 16px}
        .k,.s{color:var(--soft);font-size:13px}.v{font-size:24px;font-weight:600}section{margin:12px 0}.maps{display:grid;grid-template-columns:repeat(auto-fit,minmax(320px,1fr));gap:12px;align-items:start}.maps section{margin:0}
        svg{display:block;width:100%;height:auto;margin-top:10px}svg text{fill:var(--soft);font-size:11px}image.relief{filter:var(--relief)}
        .legend{display:flex;flex-wrap:wrap;gap:6px 18px;font-size:13px;color:var(--soft);margin-top:8px}.legend span{display:inline-flex;align-items:center;gap:6px}.legend b{width:18px;height:3px;border-radius:2px}.legend .ramp{width:90px;height:10px;border-radius:3px;background:linear-gradient(90deg,#0f4a96,#2370cd,#6aabf1,#cce3fd)}
        .scroll{overflow-x:auto}table{border-collapse:collapse;width:100%;font-size:13px;font-variant-numeric:tabular-nums;margin-top:8px}th,td{text-align:left;padding:6px 10px 6px 0;border-bottom:1px solid var(--grid);white-space:nowrap}th{color:var(--soft);font-weight:500}
        #tip{position:fixed;pointer-events:none;background:var(--ink);color:var(--page);padding:6px 9px;border-radius:6px;font-size:12px;display:none;max-width:280px;z-index:9}
        </style></head><body><main>
        <p class=sub>@FILE@ · @CATEGORY@</p>
        <div class="badge @CLASS@"><i aria-hidden=true>@ICON@</i>@STATUS@</div>
        <h1>@HEAD@</h1><p>@DETAIL@</p>@NOTES@
        <div class=tiles>@TILES@</div>
        <div class=maps id=maps></div>
        <div id=charts></div>
        <section id=table><h2>Places that fit best</h2><p class=sub>@SEARCHED@ A lower misfit is better.</p><div class=scroll><table><thead><tr><th>#</th><th>Latitude, longitude</th><th>Recording began</th><th>Misfit</th><th>Tones explained</th><th>Silent aircraft</th><th>Flights</th></tr></thead><tbody>@ROWS@</tbody></table></div>
        <p class=sub>“Silent aircraft” are low flights that should have been heard there but were not. Flights: adsb.lol contributors (ODbL). Heights: Terrain Tiles on AWS. Mains frequency: NESO.</p></section>
        </main><div id=tip role=status></div>
        <script>
        const D=@DATA@;
        const tip=document.getElementById('tip'),maps=document.getElementById('maps'),charts=document.getElementById('charts');
        const ramp=['#0f4a96','#1757ac','#1b64be','#2370cd','#257de0','#519ced','#6aabf1','#9dc8f7','#cce3fd'];
        const shade=v=>ramp[Math.max(0,Math.min(8,Math.round((v-0.3)/1*8)))];
        const show=(e,h)=>{tip.innerHTML=h;tip.style.display='block';const w=tip.offsetWidth;tip.style.left=Math.min(innerWidth-w-8,e.clientX+14)+'px';tip.style.top=(e.clientY+14)+'px'};
        const hide=()=>tip.style.display='none';
        const line=(p,c,w,x)=>`<polyline points="${p.map(q=>q.join()).join(' ')}" fill="none" stroke="${c}" stroke-width="${w}" stroke-linejoin="round" stroke-linecap="round" ${x||''}/>`;
        const pin=(x,y)=>`<circle cx="${x}" cy="${y}" r="7" fill="var(--two)" stroke="#fff" stroke-width="2.5"/>`;
        const card=(box,title,sub,body,legend)=>{const s=document.createElement('section');s.innerHTML=`<h2>${title}</h2><p class=sub>${sub}</p>${body}<div class=legend>${legend||''}</div>`;box.append(s);return s};
        const key=(c,t)=>`<span><b style="background:${c}"></b>${t}</span>`,scale='<span>Better fit <b class=ramp></b> worse</span>',dot='<span><b style="background:var(--two);width:12px;height:12px;border-radius:50%"></b>Best place</span>';
        if(D.uk.best){
          const u=D.uk;
          const s=card(maps,'Where in the UK','Candidate places in 20 km squares, over the 100 km National Grid',
            `<svg viewBox="0 0 ${u.w} ${u.h}" role="img" aria-label="Map of the UK with candidate places"><image class=relief href="${u.img}" width="${u.w}" height="${u.h}"/>`
            +u.grid.lines.map(l=>line(l,'var(--soft)',0.6,'opacity=".45"')).join('')+u.grid.names.map(q=>`<text x="${q[0]}" y="${q[1]}" style="font-size:9px" opacity=".8">${q[2]}</text>`).join('')
            +u.cells.map((c,i)=>`<rect data-i="${i}" x="${c[0]}" y="${c[1]}" width="${c[2]}" height="${c[3]}" rx="1.5" fill="${shade(c[4])}" stroke="var(--surface)" stroke-width=".8"/>`).join('')+pin(...u.best)+'</svg>',scale+dot);
          s.querySelector('svg').onmousemove=e=>{const i=e.target.dataset.i;if(i===undefined)return hide();const c=u.cells[i];show(e,`<b>${c[5]}</b><br>Misfit ${c[4]}%<br>${c[6]}`)};s.querySelector('svg').onmouseleave=hide;
        }
        if(D.zoom){
          const z=D.zoom,names=[...new Set(z.tracks.map(t=>t.f))],m=z.w/2;
          const s=card(maps,'Close-up of the best place','10 km across; each square is 250 m',
            `<svg viewBox="0 0 ${z.w} ${z.h}" role="img" aria-label="Close-up map of the best place"><image class=relief href="${z.img}" width="${z.w}" height="${z.h}"/>`
            +z.cells.map((c,i)=>`<rect data-i="${i}" x="${c[0]-z.size/2}" y="${c[1]-z.size/2}" width="${z.size}" height="${z.size}" fill="${shade(c[2])}" opacity=".85"/>`).join('')
            +z.tracks.map((t,i)=>line(t.p,'var(--surface)',4.5)+line(t.p,'var(--three)',2.2,`data-t="${i}"`)).join('')+pin(m,m)
            +`<g transform="translate(14 ${z.h-16})"><rect x="-6" y="-16" width="${2*z.km+12}" height="24" rx="4" fill="var(--surface)" opacity=".85"/><path d="M0 -4V0H${2*z.km}V-4" stroke="var(--ink)" fill="none"/><text x="${z.km}" y="-4" text-anchor="middle">2 km</text></g></svg>`,
            scale+dot+key('var(--three)','Flight path: '+names.join(', ')));
          s.querySelector('svg').onmousemove=e=>{const d=e.target.dataset;if(d.t!==undefined)show(e,z.tracks[d.t].f);else if(d.i!==undefined)show(e,`Misfit ${z.cells[d.i][2]}%`);else hide()};s.querySelector('svg').onmouseleave=hide;
        }
        function plot(title,sub,o){
          const W=980,H=o.h||300,L=52,R=12,T=10,B=30,x=t=>L+(t-o.x0)/(o.x1-o.x0)*(W-L-R),y=v=>T+(1-(o.f(v)-o.f(o.y0))/(o.f(o.y1)-o.f(o.y0)))*(H-T-B);
          let g=o.under?o.under(x,y,W,H):'';
          for(const v of o.ticks)g+=`<line x1="${L}" x2="${W-R}" y1="${y(v)}" y2="${y(v)}" stroke="var(--grid)"/><text x="${L-8}" y="${y(v)+4}" text-anchor="end">${o.fmt(v)}</text>`;
          const span=o.x1-o.x0,step=[10,20,30,60,120,300,600].find(q=>span/q<=11)||1200;
          for(let t=Math.ceil(o.x0/step)*step;t<=o.x1;t+=step)g+=`<text x="${x(t)}" y="${H-10}" text-anchor="middle">${t} s</text>`;
          g+=`<line x1="${L}" x2="${W-R}" y1="${H-B}" y2="${H-B}" stroke="var(--axis)"/>`+(o.over?o.over(x,y,H-B,T):'');
          for(const s of o.series){let p=[];const flush=()=>{if(p.length>1)g+=line(p,s.c,2,s.dash?'stroke-dasharray="6 5"':'');p=[]};s.y.forEach((v,i)=>{if(v===null)flush();else p.push([x(s.t+i).toFixed(1),y(v).toFixed(1)])});flush()}
          const c=card(charts,title,sub,`<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${title}">${g}<line class=cross y1="${T}" y2="${H-B}" stroke="var(--axis)" visibility="hidden"/><rect x="${L}" y="${T}" width="${W-L-R}" height="${H-T-B}" fill="transparent"/></svg>`,o.legend),v=c.querySelector('svg'),k=c.querySelector('.cross');
          v.onmousemove=e=>{const r=v.getBoundingClientRect(),q=(e.clientX-r.left)/r.width*W,t=o.x0+(q-L)/(W-L-R)*(o.x1-o.x0);if(t<o.x0||t>o.x1){k.setAttribute('visibility','hidden');return hide()}
            k.setAttribute('x1',q);k.setAttribute('x2',q);k.setAttribute('visibility','visible');const a=o.series.map(s=>{const w=s.y[Math.round(t-s.t)];return w==null?'':`<br>${s.n}: ${o.val(w)}`}).join('');show(e,`<b>${Math.round(t)} s</b>${a}`)};
          v.onmouseleave=()=>{k.setAttribute('visibility','hidden');hide()};
        }
        const S=D.spec;
        plot('Aircraft tones','Propeller pitch through the recording, over the sound itself (grey)',{x0:0,x1:S.end,y0:S.lo,y1:S.hi,f:Math.log,ticks:[50,70,100,140],fmt:v=>v+' Hz',val:v=>v.toFixed(1)+' Hz',
          under:(x,y)=>`<image href="${S.img}" x="${x(S.t0)}" y="${y(S.hi)}" width="${x(S.t1)-x(S.t0)}" height="${y(S.lo)-y(S.hi)}" preserveAspectRatio="none"/>`,
          over:(x,y,b,t)=>S.cuts.map(c=>`<line x1="${x(c)}" x2="${x(c)}" y1="${t}" y2="${b}" stroke="var(--ink)" stroke-dasharray="2 4"/><text x="${x(c)+5}" y="${t+12}">likely cut</text>`).join(''),
          series:[...S.heard.map(h=>({...h,c:'var(--one)',n:'Heard'})),...S.pred.map(h=>({...h,c:'var(--two)',n:'Predicted, '+h.f,dash:1}))],
          legend:S.heard.length?key('var(--one)','Heard')+(S.pred.length?key('var(--two)','Predicted at the best place from the flight data (dashed)'):''):'No aircraft tone was found.'});
        if(D.hum){const h=D.hum,a=[...h.heard,...h.grid].filter(v=>v!==null),lo=Math.floor(Math.min(...a)*50-.2)/50,hi=Math.ceil(Math.max(...a)*50+.2)/50,k=[];for(let v=lo;v<=hi+1e-6;v+=0.02)k.push(+v.toFixed(2));
          plot('Mains hum against the national grid',`Recording began ${h.when}. Typical difference ${h.rms} Hz; the next best time differs by ${h.next} Hz`,{h:240,x0:h.t0,x1:h.t0+h.heard.length,y0:lo,y1:hi,f:v=>v,ticks:k.length>7?k.filter((_,i)=>i%2==0):k,fmt:v=>v.toFixed(2),val:v=>v.toFixed(3)+' Hz',
          series:[{t:h.t0,y:h.grid,c:'var(--two)',n:'Grid'},{t:h.t0,y:h.heard,c:'var(--one)',n:'Heard',dash:1}],legend:key('var(--two)','Grid (NESO)')+key('var(--one)','Heard in the recording (dashed)')})}
        if(!D.uk.best)document.getElementById('table').remove();
        </script></body></html>
        """;
}
