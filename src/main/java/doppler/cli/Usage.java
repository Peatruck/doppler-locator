package doppler.cli;

/** The help that is printed when the program is run without a valid command. */
public final class Usage {
    public static final String TEXT = """
        find video.mp4 [--from 2026-01-01T12:00:00Z --to 2026-01-01T13:00:00Z | --date 2026-01-01]
               [--data folder] [--report video-report.html] [--temperature 18]
               say what can be heard in a video or sound file, and where in the UK it was recorded;
               --from and --to bound when the recording started, --date is the UK day, and with neither
               all the data held is searched; writes a report with maps;
               --data is doppler-data/uk beside this project unless given
        import --archive part.aa,part.ab --out day.flights
               keep the UK flights from an adsb.lol daily archive
        search --wav clip.wav --from 2026-01-01T12:00:00Z --to 2026-01-01T13:00:00Z --flights day.flights
               [--skip 0] [--length 200] [--dem dem.asc] [--max-altitude 5000] [--temperature 20]
               find aircraft, place and time together when the start (between --from and --to) is only roughly known;
               --skip and --length pick an unedited stretch of the clip, in seconds
        locate --wav clip.wav --start 2026-01-01T12:00:00Z --flights flights.csv
               [--dem dem.asc] [--time-error 1] [--min-pitch 70] [--max-pitch 130] [--range 8000]
               [--temperature 14] [--wind-east 0] [--wind-north 0]
               flights.csv columns: flight_id,time,lat,lon,alt_m,speed_mps,track_deg,vrate_mps
               dem.asc: Esri ASCII grid in WGS84 degrees; its heights and alt_m must share a datum
        simulate [trials]     measure accuracy on invented flights with known answers""";

    private Usage() {}
}
