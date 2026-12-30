package doppler.search;

import doppler.acoustics.DopplerModel;
import doppler.acoustics.SoundBlocking;
import doppler.audio.Spectrogram;
import doppler.flight.AircraftFix;
import doppler.flight.AircraftState;
import doppler.flight.FlightPath;
import doppler.flight.FlightTrack;
import doppler.geo.EnuPoint;
import doppler.geo.GeoPoint;
import doppler.geo.LocalFrame;
import doppler.geo.Terrain;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Finds the ground points where a flight would have produced the recorded sound when the start time is known closely.
 * It adds up the spectrogram along each predicted Doppler curve, so it can use tones too faint to trace.
 */
public final class SpectrumMatcher {
    /**
     * @param clipStart     Unix time of the first sample, for example from mains hum
     * @param timeError     one-sigma uncertainty of the start in seconds
     * @param minPitch      lowest engine pitch to try, in Hz
     * @param maxPitch      highest engine pitch to try, in Hz
     * @param range         greatest distance of the listener from the flight path, in metres
     * @param allowBlocking whether hills quieten the sound
     */
    public record Config(double clipStart, double timeError, DopplerModel doppler, double minPitch, double maxPitch,
                         double range, boolean allowBlocking) {
        public static final double DEFAULT_MIN_PITCH = 70;
        public static final double DEFAULT_MAX_PITCH = 130;
        public static final double DEFAULT_RANGE = 8000;
        private static final double DEFAULT_SOUND_SPEED = 340;

        public static Config withDefaults(double clipStart, double timeError) {
            return new Config(clipStart, timeError, new DopplerModel(DEFAULT_SOUND_SPEED, 0, 0),
                DEFAULT_MIN_PITCH, DEFAULT_MAX_PITCH, DEFAULT_RANGE, true);
        }

        public Config withDoppler(DopplerModel newDoppler) {
            return new Config(clipStart, timeError, newDoppler, minPitch, maxPitch, range, allowBlocking);
        }

        public Config withBlocking(boolean newAllowBlocking) {
            return new Config(clipStart, timeError, doppler, minPitch, maxPitch, range, newAllowBlocking);
        }
    }

    /**
     * One possible listener position.
     *
     * @param score      relative evidence, higher is better
     * @param clockShift seconds by which the clip started later than the given start
     * @param pitch      engine pitch in Hz
     * @param slantRange direct distance to the aircraft at its nearest, in metres
     */
    public record Match(FlightTrack flight, GeoPoint place, double score, double clockShift, double pitch,
                        double slantRange) {}

    /** Neighbouring frames and bins overlap, so they count as fewer independent observations. */
    private static final double OVERLAP_FACTOR = 1.8;
    /** Smallest clock error allowed for, in seconds: one frame. */
    private static final double MIN_TIME_ERROR = 0.25;
    /** Clock shifts are tried out to this many times the clock error, and at least two frames. */
    private static final double TIME_ERRORS_TRIED = 3;
    private static final int MIN_SHIFT_FRAMES = 2;

    /** Metres between the first points tried. */
    private static final double GRID_SPACING = 200;
    /** Points kept from each flight, and then from all flights, for each answer wanted. */
    private static final int REFINED_POINTS_PER_ANSWER = 4;
    private static final double MIN_METRES_BETWEEN_ROUGH_POINTS = 500;
    private static final double MIN_METRES_BETWEEN_ANSWERS = 300;
    /** Refinement stops when its steps are shorter than this many metres. */
    private static final double SMALLEST_STEP = 10;
    private static final int MAX_MOVES_PER_STEP = 6;
    /** Pitch bins and frames to try around those of a match close by. */
    private static final int NEARBY_BIN_REACH = 15;
    private static final int NEARBY_SHIFT_REACH = 6;

    /** Seconds of flight data used before the clip starts, since distant sound arrives late. */
    private static final double SOUND_DELAY_ALLOWANCE = 25;
    /** Flights with no fix within this many seconds of the clip are skipped. */
    private static final double FIX_MARGIN = 30;

    private final Spectrogram spectrogram;
    private final Terrain terrain;
    private final Config config;
    /** Most frames that the clip may be shifted, either way. */
    private final int maxShift;

    public SpectrumMatcher(Spectrogram spectrogram, Terrain terrain, Config config) {
        this.spectrogram = spectrogram;
        this.terrain = terrain;
        this.config = config;
        maxShift = Math.max(MIN_SHIFT_FRAMES,
            (int) Math.ceil(TIME_ERRORS_TRIED * config.timeError / Spectrogram.FRAME_INTERVAL));
    }

    /** Distinct locations, best first. */
    public List<Match> locate(List<FlightTrack> flights, int count) {
        int refinedCount = REFINED_POINTS_PER_ANSWER * count;
        List<Point> rough = new ArrayList<>();
        for (FlightTrack flight : flights) {
            Scene scene = Scene.of(flight, this);
            if (scene != null) {
                rough.addAll(bestApart(roughPoints(scene), MIN_METRES_BETWEEN_ROUGH_POINTS, refinedCount));
            }
        }
        List<Point> refined = bestApart(rough, 0, refinedCount).parallelStream().map(this::refine).toList();
        return bestApart(refined, MIN_METRES_BETWEEN_ANSWERS, count).stream().map(Point::match).toList();
    }

    /** One flight while the clip ran, in its own local frame. */
    private record Scene(FlightTrack flight, LocalFrame frame, FlightPath path, List<EnuPoint> pathPoints,
                         double west, double east, double south, double north) {

        /** Null when the flight has no data for the clip. */
        static Scene of(FlightTrack flight, SpectrumMatcher matcher) {
            double clipStart = matcher.config.clipStart;
            double from = clipStart - SOUND_DELAY_ALLOWANCE - matcher.maxShift * Spectrogram.FRAME_INTERVAL;
            double to = clipStart + (matcher.spectrogram.frames() + matcher.maxShift) * Spectrogram.FRAME_INTERVAL;
            List<AircraftFix> fixes = flight.fixesBetween(from - FIX_MARGIN, to + FIX_MARGIN);
            if (fixes.size() < 2) {
                return null;
            }
            AircraftFix middle = fixes.get(fixes.size() / 2);
            LocalFrame frame = new LocalFrame(middle.latitude(), middle.longitude());
            FlightPath path = new FlightPath(flight, frame);

            List<EnuPoint> pathPoints = new ArrayList<>();
            AircraftState state = new AircraftState();
            for (double time = from; time <= to; time += 1) {
                if (path.stateAt(time, state)) {
                    pathPoints.add(new EnuPoint(state.east, state.north, state.up));
                }
            }
            if (pathPoints.isEmpty()) {
                return null;
            }
            return new Scene(flight, frame, path, pathPoints,
                pathPoints.stream().mapToDouble(EnuPoint::east).min().orElseThrow(),
                pathPoints.stream().mapToDouble(EnuPoint::east).max().orElseThrow(),
                pathPoints.stream().mapToDouble(EnuPoint::north).min().orElseThrow(),
                pathPoints.stream().mapToDouble(EnuPoint::north).max().orElseThrow());
        }

        boolean passesWithin(double distance, double pointEast, double pointNorth) {
            for (EnuPoint point : pathPoints) {
                if (Math.hypot(point.east() - pointEast, point.north() - pointNorth) < distance) {
                    return true;
                }
            }
            return false;
        }
    }

    private record Point(Scene scene, double east, double north, Match match) {}

    private List<Point> roughPoints(Scene scene) {
        double range = config.range;
        int columns = (int) ((scene.east - scene.west + 2 * range) / GRID_SPACING) + 1;
        int rows = (int) ((scene.north - scene.south + 2 * range) / GRID_SPACING) + 1;
        return IntStream.range(0, columns * rows).parallel().mapToObj(i -> {
            double east = scene.west - range + (i % columns) * GRID_SPACING;
            double north = scene.south - range + (i / columns) * GRID_SPACING;
            return scene.passesWithin(range, east, north) ? score(scene, east, north, Detail.ROUGH, null) : null;
        }).filter(Objects::nonNull).toList();
    }

    /** Best-scoring points, with no two for the same flight closer together than the given distance. */
    private static List<Point> bestApart(List<Point> points, double minDistance, int count) {
        List<Point> bestFirst = points.stream()
            .sorted(Comparator.comparingDouble((Point point) -> point.match.score).reversed()).toList();
        List<Point> kept = new ArrayList<>();
        for (Point point : bestFirst) {
            if (kept.stream().noneMatch(other -> other.scene == point.scene
                    && Math.hypot(other.east - point.east, other.north - point.north) < minDistance)) {
                kept.add(point);
            }
            if (kept.size() == count) {
                break;
            }
        }
        return kept;
    }

    /** Moves to better neighbouring points in ever smaller steps. */
    private Point refine(Point rough) {
        Point best = score(rough.scene, rough.east, rough.north, Detail.FULL, null);
        if (best == null) {
            return rough;
        }
        for (double step = GRID_SPACING / 2; step >= SMALLEST_STEP; step /= 2) {
            for (int move = 0; move < MAX_MOVES_PER_STEP; move++) {
                Point centre = best;
                for (GridStep neighbour : GridStep.NEIGHBOURS) {
                    Point point = score(rough.scene, centre.east + neighbour.east() * step,
                        centre.north + neighbour.north() * step, Detail.FULL, centre.match);
                    if (point != null && point.match.score > best.match.score) {
                        best = point;
                    }
                }
                if (best == centre) {
                    break;
                }
            }
        }
        return best;
    }

    /**
     * How thoroughly a point is scored. Strides skip frames, pitch bins and clock shifts.
     *
     * @param blockingInterval frames between checks for hills in the way, which are slow
     */
    private record Detail(int frameStride, int pitchStride, int shiftStride, int blockingInterval) {
        static final Detail ROUGH = new Detail(2, 3, 2, 16);
        static final Detail FULL = new Detail(1, 1, 1, 8);
    }

    /**
     * What a listener should have heard from the aircraft. Arrays are indexed by spectrogram frame, starting
     * maxShift frames before the clip so that shifted clocks are covered.
     *
     * @param weights    how much each frame should count, or 0 without flight data
     * @param pitchShift Doppler shift in spectrogram bins
     * @param nearest    shortest distance to the aircraft, in metres
     */
    private record Prediction(double[] weights, int[] pitchShift, double greatestWeight, double nearest) {}

    /** Pitches and clock shifts to try, both inclusive. Clock shifts count from maxShift frames early. */
    private record TrialRange(int minBin, int maxBin, int minShift, int maxShift) {}

    /**
     * Scores one listener position, or returns null when the flight or terrain does not cover it.
     *
     * @param nearbyMatch a match a short distance away, which limits what is worth trying, or null
     */
    private Point score(Scene scene, double east, double north, Detail detail, Match nearbyMatch) {
        GeoPoint place = scene.frame.toGeo(east, north);
        double ground = terrain.elevation(place);
        if (Double.isNaN(ground)) {
            return null;
        }
        Prediction prediction = predict(scene, place, ground + Terrain.LISTENER_HEIGHT, detail);
        if (prediction.greatestWeight == 0) {
            return null;
        }
        Match match = bestAlignment(scene.flight, place, prediction, detail, trialRange(nearbyMatch));
        return match == null ? null : new Point(scene, east, north, match);
    }

    private Prediction predict(Scene scene, GeoPoint place, double listenerHeight, Detail detail) {
        EnuPoint listener = scene.frame.toEnu(place, listenerHeight);
        int length = spectrogram.frames() + 2 * maxShift;
        double[] weights = new double[length];
        int[] pitchShift = new int[length];
        AircraftState emission = new AircraftState();
        double nearest = Double.MAX_VALUE;
        double greatestWeight = 0;
        double lossDb = 0;
        int nextBlockingCheck = 0;
        for (int i = 0; i < length; i += detail.frameStride) {
            double time = config.clipStart + Spectrogram.FIRST_FRAME_TIME + (i - maxShift) * Spectrogram.FRAME_INTERVAL;
            double ratio = config.doppler.pitchRatio(scene.path, listener, time, emission);
            if (!(ratio > 0)) {
                continue;
            }
            if (config.allowBlocking && i >= nextBlockingCheck) {
                lossDb = blockingLoss(scene, place, listenerHeight, listener, emission);
                nextBlockingCheck = i + detail.blockingInterval;
            }
            double distance = emission.distanceTo(listener);
            nearest = Math.min(nearest, distance);
            // Trust the parts expected to be loudest, but only partly: wind and weather change loudness.
            weights[i] = Math.sqrt(SoundBlocking.amplitudeFactor(lossDb) / distance);
            pitchShift[i] = (int) Math.round(Math.log(ratio) / Spectrogram.LOG_FREQUENCY_STEP);
            greatestWeight = Math.max(greatestWeight, weights[i]);
        }
        return new Prediction(weights, pitchShift, greatestWeight, nearest);
    }

    private double blockingLoss(Scene scene, GeoPoint place, double listenerHeight, EnuPoint listener,
        AircraftState aircraft) {
        GeoPoint below = scene.frame.toGeo(aircraft.east, aircraft.north);
        double aircraftHeight = aircraft.up - scene.frame.toEnu(below, 0).up();
        return SoundBlocking.lossDb(terrain, place, listenerHeight, below, aircraftHeight,
            Math.max(1, aircraft.horizontalDistanceTo(listener)));
    }

    private TrialRange trialRange(Match nearbyMatch) {
        int minBin = nearestBin(config.minPitch);
        int maxBin = nearestBin(config.maxPitch);
        if (nearbyMatch == null) {
            return new TrialRange(minBin, maxBin, 0, 2 * maxShift);
        }
        int bin = nearestBin(nearbyMatch.pitch);
        int shift = maxShift + (int) Math.round(nearbyMatch.clockShift / Spectrogram.FRAME_INTERVAL);
        return new TrialRange(Math.max(minBin, bin - NEARBY_BIN_REACH), Math.min(maxBin, bin + NEARBY_BIN_REACH),
            Math.max(0, shift - NEARBY_SHIFT_REACH), Math.min(2 * maxShift, shift + NEARBY_SHIFT_REACH));
    }

    private static int nearestBin(double frequency) {
        return (int) Math.round(Spectrogram.binPosition(frequency));
    }

    /** Tries every clock shift and engine pitch in range, and returns the best, or null with too little flight data. */
    private Match bestAlignment(FlightTrack flight, GeoPoint place, Prediction prediction, Detail detail,
        TrialRange range) {
        int frames = spectrogram.frames();
        int stride = detail.frameStride;
        float[] brightness = spectrogram.brightness();
        // For each frame used: where bin 0 of the Doppler-shifted spectrum lies in the brightness array, and its
        // weight.
        int[] offsets = new int[frames];
        float[] weights = new float[frames];

        double bestScore = Double.NEGATIVE_INFINITY;
        double bestClockShift = 0;
        double bestPitch = 0;
        for (int shift = range.minShift; shift <= range.maxShift; shift += detail.shiftStride) {
            int used = 0;
            double sumOfSquaredWeights = 0;
            for (int frame = (stride - shift % stride) % stride; frame < frames; frame += stride) {
                if (prediction.weights[frame + shift] == 0) {
                    continue;
                }
                weights[used] = (float) (prediction.weights[frame + shift] / prediction.greatestWeight);
                sumOfSquaredWeights += weights[used] * weights[used];
                int pitchShift = Math.max(-range.minBin,
                    Math.min(Spectrogram.BINS - 1 - range.maxBin, prediction.pitchShift[frame + shift]));
                offsets[used++] = frame * Spectrogram.BINS + pitchShift;
            }
            if (used * stride < frames / 2) {
                continue;
            }
            double clockShift = (shift - maxShift) * Spectrogram.FRAME_INTERVAL;
            double deviations = clockShift / Math.max(MIN_TIME_ERROR, config.timeError);
            double clockPenalty = deviations * deviations / 2;
            double toDeviations = Math.sqrt(stride / sumOfSquaredWeights) / OVERLAP_FACTOR;
            for (int bin = range.minBin; bin <= range.maxBin; bin += detail.pitchStride) {
                float sum = 0;
                for (int i = 0; i < used; i++) {
                    sum += weights[i] * brightness[offsets[i] + bin];
                }
                double signal = sum * toDeviations;
                double score = Math.signum(signal) * signal * signal / 2 - clockPenalty;
                if (score > bestScore) {
                    bestScore = score;
                    bestClockShift = clockShift;
                    bestPitch = Spectrogram.frequency(bin);
                }
            }
        }
        return bestScore == Double.NEGATIVE_INFINITY ? null
            : new Match(flight, place, bestScore, bestClockShift, bestPitch, prediction.nearest);
    }
}
