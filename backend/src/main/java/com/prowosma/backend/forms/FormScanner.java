package com.prowosma.backend.forms;

/** Checks an uploaded file for malware. NOT_SCANNED means no scanner is set up, so the file stays in quarantine and can't be opened. */
public interface FormScanner {
    enum Verdict { CLEAN, INFECTED, NOT_SCANNED, ERROR }
    Verdict scan(byte[] data);
}
