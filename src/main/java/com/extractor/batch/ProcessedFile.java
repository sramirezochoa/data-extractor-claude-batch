package com.extractor.batch;

import com.extractor.model.Invoice;
import java.io.File;

/**
 * Carries the processing outcome from InvoiceProcessor to InvoiceFileWriter.
 * A record is appropriate here — it's a plain data carrier with no lifecycle.
 */
public record ProcessedFile(File source, Invoice invoice, Status status) {

    public enum Status {
        SUCCESS,  // extracted and saved; file should move to processed/
        FAILED,   // error during extraction; file should move to failed/
        SKIPPED   // already in DB from a prior run; leave file in place
    }
}
