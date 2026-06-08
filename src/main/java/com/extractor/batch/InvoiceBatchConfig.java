package com.extractor.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.JobExecution;
import org.springframework.batch.core.JobExecutionListener;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.support.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.File;

@Configuration
public class InvoiceBatchConfig {

    private static final Logger log = LoggerFactory.getLogger(InvoiceBatchConfig.class);

    /**
     * The batch job. RunIdIncrementer assigns a new run ID on every execution,
     * which allows the job to re-run even when the previous run completed successfully.
     * This matters for directory-watching use cases where new files arrive over time.
     */
    @Bean
    public Job invoiceExtractionJob(JobRepository jobRepository,
                                    Step extractInvoicesStep,
                                    JobExecutionListener listener) {
        return new JobBuilder("invoiceExtractionJob", jobRepository)
                .incrementer(new RunIdIncrementer())
                .listener(listener)
                .start(extractInvoicesStep)
                .build();
    }

    /**
     * Chunk size = 1: each PDF goes through reader→processor→writer individually.
     * This ensures a failed PDF doesn't block other files in the same chunk.
     */
    @Bean
    public Step extractInvoicesStep(JobRepository jobRepository,
                                    PlatformTransactionManager txManager,
                                    PdfFileReader reader,
                                    InvoiceProcessor processor,
                                    InvoiceFileWriter writer) {
        return new StepBuilder("extractInvoicesStep", jobRepository)
                .<File, ProcessedFile>chunk(1, txManager)
                .reader(reader)
                .processor(processor)
                .writer(writer)
                // Skip individual files that throw unexpected exceptions —
                // don't let one bad PDF abort the whole batch.
                .faultTolerant()
                .skip(Exception.class)
                .skipLimit(Integer.MAX_VALUE)
                .build();
    }

    /** Logs job start/end with summary stats for observability. */
    @Bean
    public JobExecutionListener jobLoggingListener() {
        return new JobExecutionListener() {
            @Override
            public void beforeJob(JobExecution jobExecution) {
                log.info("=== Invoice Extraction Job STARTED (runId={}) ===",
                        jobExecution.getJobParameters().getLong("run.id"));
            }

            @Override
            public void afterJob(JobExecution jobExecution) {
                log.info("=== Invoice Extraction Job {} — read={} write={} skip={} ===",
                        jobExecution.getStatus(),
                        jobExecution.getStepExecutions().stream()
                                .mapToLong(s -> s.getReadCount()).sum(),
                        jobExecution.getStepExecutions().stream()
                                .mapToLong(s -> s.getWriteCount()).sum(),
                        jobExecution.getStepExecutions().stream()
                                .mapToLong(s -> s.getSkipCount()).sum());
            }
        };
    }
}
