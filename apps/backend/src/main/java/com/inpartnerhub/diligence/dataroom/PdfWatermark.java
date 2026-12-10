package com.inpartnerhub.diligence.dataroom;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;

/**
 * The data room's viewer watermark (PRD DOC-04) for other modules' PDF downloads, e.g. issued reports: every page is
 * stamped with the current user's name, e-mail, IP address and the time; without print permission the file is
 * encrypted with the print right removed.
 */
public interface PdfWatermark {

    record Stamp(String name, String email, String ipAddress, Instant at, ZoneId zone) {
    }

    void stampForCurrentUser(Path pdf, boolean printAllowed, OutputStream out) throws IOException;

    /** Captures identity, timestamp and servlet IP on the request thread before streaming async responses. */
    default Stamp captureForCurrentUser() {
        return null;
    }

    default void stamp(Path pdf, Stamp stamp, boolean printAllowed, OutputStream out) throws IOException {
        stampForCurrentUser(pdf, printAllowed, out);
    }
}
