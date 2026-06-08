package com.extractor.batch;

import com.extractor.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.item.ItemReader;
import org.springframework.batch.item.NonTransientResourceException;
import org.springframework.batch.item.ParseException;
import org.springframework.batch.item.UnexpectedInputException;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

/**
 * Spring Batch ItemReader that yields one PDF File at a time from the input directory.
 * Returns null when exhausted, which signals Spring Batch to stop the step.
 */
@Component
public class PdfFileReader implements ItemReader<File> {

    private static final Logger log = LoggerFactory.getLogger(PdfFileReader.class);

    private final AppProperties props;
    // Lazy-initialised so the input dir is scanned at job execution time, not at bean creation
    private Deque<File> pendingFiles;

    public PdfFileReader(AppProperties props) {
        this.props = props;
    }

    @Override
    public File read() throws Exception, UnexpectedInputException, ParseException, NonTransientResourceException {
        if (pendingFiles == null) {
            pendingFiles = scanInputDirectory();
        }
        File next = pendingFiles.poll();
        if (next != null) {
            log.debug("Reader yielding: {}", next.getName());
        }
        return next;  // null signals end-of-input to Spring Batch
    }

    private Deque<File> scanInputDirectory() {
        File dir = new File(props.inputDir());
        if (!dir.exists()) {
            dir.mkdirs();
            log.warn("Input directory did not exist, created: {}", dir.getAbsolutePath());
        }

        File[] pdfs = dir.listFiles((d, name) -> name.toLowerCase().endsWith(".pdf"));
        if (pdfs == null || pdfs.length == 0) {
            log.info("No PDF files found in: {}", dir.getAbsolutePath());
            return new ArrayDeque<>();
        }

        Arrays.sort(pdfs);  // deterministic processing order across runs
        log.info("Found {} PDF file(s) in: {}", pdfs.length, dir.getAbsolutePath());
        return new ArrayDeque<>(Arrays.asList(pdfs));
    }
}
