package com.extractor.batch;

import com.extractor.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Moves each processed PDF to either the "processed" or "failed" directory
 * so the next run won't pick it up again. SKIPPED files are left in place.
 */
@Component
public class InvoiceFileWriter implements ItemWriter<ProcessedFile> {

    private static final Logger log = LoggerFactory.getLogger(InvoiceFileWriter.class);

    private final AppProperties props;

    public InvoiceFileWriter(AppProperties props) {
        this.props = props;
    }

    @Override
    public void write(Chunk<? extends ProcessedFile> chunk) throws Exception {
        for (ProcessedFile item : chunk) {
            switch (item.status()) {
                case SUCCESS -> moveFile(item.source(), props.processedDir());
                case FAILED  -> moveFile(item.source(), props.failedDir());
                case SKIPPED -> log.debug("Left in place (skipped): {}", item.source().getName());
            }
        }
    }

    private void moveFile(File source, String targetDirPath) {
        try {
            File targetDir = new File(targetDirPath);
            targetDir.mkdirs();
            Path target = targetDir.toPath().resolve(source.getName());
            Files.move(source.toPath(), target, StandardCopyOption.REPLACE_EXISTING);
            log.info("Moved {} → {}", source.getName(), target);
        } catch (IOException e) {
            // Log and continue — a move failure shouldn't abort the whole job
            log.error("Failed to move file '{}': {}", source.getName(), e.getMessage());
        }
    }
}
