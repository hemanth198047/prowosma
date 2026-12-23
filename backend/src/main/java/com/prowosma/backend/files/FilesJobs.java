package com.prowosma.backend.files;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class FilesJobs {
    private static final Logger log = LoggerFactory.getLogger(FilesJobs.class);
    private final FilesService files;
    public FilesJobs(FilesService files) { this.files = files; }

    /** Removes files that have sat in the recycle bin past the limit, unless a legal hold or retention date applies. */
    @Scheduled(cron = "0 30 3 * * *")
    public void sweep() {
        try { int n = files.sweepBin(); if (n > 0) log.info("recycle bin: {} file(s) deleted for good", n); }
        catch (RuntimeException e) { log.warn("recycle bin sweep failed: {}", e.getClass().getSimpleName()); }
    }
}
