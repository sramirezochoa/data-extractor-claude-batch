package com.extractor.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Represents either the vendor (sender) or customer (recipient) on an invoice.
 * A single class covers both roles — avoids duplication since the fields are identical.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Party(
        String name,
        String address,
        String email,
        String phone,
        String taxId   // VAT number, EIN, etc. — not always present
) {}
