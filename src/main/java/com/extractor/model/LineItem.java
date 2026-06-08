package com.extractor.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;

/**
 * A single line on an invoice. Using a record because line items are
 * value objects — immutable, equality by content, no lifecycle of their own.
 */
@JsonIgnoreProperties(ignoreUnknown = true)  // Claude may include extra fields for unusual invoice formats
public record LineItem(
        String description,
        Double quantity,
        BigDecimal unitPrice,
        BigDecimal totalPrice,
        String unit  // e.g. "hrs", "pcs", "kg" — optional, varies by vendor
) {}
