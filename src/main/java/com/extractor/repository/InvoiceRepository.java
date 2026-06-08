package com.extractor.repository;

import com.extractor.model.Invoice;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface InvoiceRepository extends MongoRepository<Invoice, String> {

    // Used to skip re-processing if the same invoice number was already stored
    Optional<Invoice> findByInvoiceNumber(String invoiceNumber);

    boolean existsBySourceFile(String sourceFile);
}
