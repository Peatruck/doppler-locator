package doppler.flight;

import java.util.regex.Pattern;

/** Recognises jets, which have no propeller tone to match. Unknown types count as possible propeller aircraft. */
public final class JetTypes {
    private static final Pattern JET_TYPE_CODE = Pattern.compile(String.join("|",
        "A3..", "A2[0-9]N", "BCS.",                                       // Airbus
        "B7..", "B3.M", "MD..",                                           // Boeing and McDonnell Douglas
        "E1[3479].", "E2[89].", "E[57]5.", "EA50",                        // Embraer and Eclipse
        "CRJ.", "CL[36].", "GL..", "LJ..",                                // Bombardier and Learjet
        "C25.", "C5[0-9].", "C6[58].", "C7[05].",                         // Cessna Citation
        "GA[567].", "F2TH", "F9..", "FA..", "H25.", "HDJT",               // other business jets
        "B46.", "RJ..",                                                   // BAe 146 and Avro RJ
        "EUFI", "F35", "HAWK", "K35.", "C17"));                           // military

    private JetTypes() {}

    public static boolean isJet(String typeCode) {
        return JET_TYPE_CODE.matcher(typeCode).matches();
    }
}
