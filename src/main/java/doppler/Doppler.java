package doppler;

/** What a fixed listener hears from a moving source, allowing for the sound's travel time and a steady wind. */
record Doppler(double soundSpeed, double windE, double windN) {

    /**
     * Fills s with the aircraft state when it emitted the sound heard at time t.
     * Returns heard/emitted frequency, or NaN without flight data. s[6] is the travel time.
     */
    double ratio(FlightTrack.Path3 path, double x, double y, double z, double t, double[] s) {
        double tau = 0;
        for (int i = 0; i < 40; i++) {
            if (!path.at(t - tau, s)) {
                // The first guess (no delay) can fall past the end of the data when the true emission does not.
                if (i == 0) { tau = 1; continue; }
                return Double.NaN;
            }
            double dx = x - s[0] - windE * tau, dy = y - s[1] - windN * tau, dz = z - s[2];
            double next = Math.sqrt(dx * dx + dy * dy + dz * dz) / soundSpeed;
            boolean done = Math.abs(next - tau) < 1e-6;
            tau = next;
            if (done) break;
        }
        double k = 1 / (soundSpeed * tau);
        double nx = (x - s[0] - windE * tau) * k, ny = (y - s[1] - windN * tau) * k, nz = (z - s[2]) * k;
        double c = soundSpeed + nx * windE + ny * windN;
        s[6] = tau;
        return c / (c - nx * s[3] - ny * s[4] - nz * s[5]);
    }
}