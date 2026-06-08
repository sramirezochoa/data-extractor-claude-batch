package com.extractor.batch;

import com.extractor.config.AppProperties;
import com.extractor.model.Invoice;
import com.extractor.repository.InvoiceRepository;
import com.extractor.service.ClaudeInvoiceService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;

/**
 * Spring Batch ItemProcessor: receives a PDF File, extracts its text with PDFBox,
 * sends the text to Claude (which calls save_invoice to persist the data), and
 * returns the saved Invoice for the writer to move the source file.
 */
@Component
public class InvoiceProcessor implements ItemProcessor<File, ProcessedFile> {

    private static final Logger log = LoggerFactory.getLogger(InvoiceProcessor.class);

    private final ClaudeInvoiceService claudeService;
    private final InvoiceRepository invoiceRepository;
    private final AppProperties props;

    public InvoiceProcessor(ClaudeInvoiceService claudeService,
                            InvoiceRepository invoiceRepository,
                            AppProperties props) {
        this.claudeService = claudeService;
        this.invoiceRepository = invoiceRepository;
        this.props = props;
    }

    @Override
    public ProcessedFile process(File pdfFile) throws Exception {
        // Skip files that were already persisted in a previous run — idempotent re-runs
        if (invoiceRepository.existsBySourceFile(pdfFile.getName())) {
            log.info("Skipping already-processed file: {}", pdfFile.getName());
            return new ProcessedFile(pdfFile, null, ProcessedFile.Status.SKIPPED);
        }

        log.info("Processing: {}", pdfFile.getName());
        try {
            String text = extractText(pdfFile);
            if (text.isBlank()) {
                log.warn("PDF yielded no extractable text (scanned image?): {}", pdfFile.getName());
                return new ProcessedFile(pdfFile, null, ProcessedFile.Status.FAILED);
            }

            Invoice invoice = claudeService.extractAndSave(text, pdfFile.getName());

            if (invoice == null) {
                log.warn("Claude did not produce an invoice for: {}", pdfFile.getName());
                return new ProcessedFile(pdfFile, null, ProcessedFile.Status.FAILED);
            }

            log.info("Extracted and saved: {}", invoice);
            return new ProcessedFile(pdfFile, invoice, ProcessedFile.Status.SUCCESS);

        } catch (Exception e) {
            log.error("Error processing {}: {}", pdfFile.getName(), e.getMessage(), e);
            return new ProcessedFile(pdfFile, null, ProcessedFile.Status.FAILED);
        }
    }

    /** Uses PDFBox to extract plain text from all pages of a PDF. */
    private String extractText(File pdfFile) throws IOException {
        // PDFBox 3.x replaced PDDocument.load() with Loader.getPDDocument()
        try (PDDocument doc = Loader.loadPDF(pdfFile)) {
            PDFTextStripper stripper = new PDFTextStripper();
            return stripper.getText(doc);
        }
    }
}
