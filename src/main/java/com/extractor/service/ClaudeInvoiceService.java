package com.extractor.service;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.extractor.config.AppProperties;
import com.extractor.model.Invoice;
import com.extractor.model.LineItem;
import com.extractor.model.Party;
import com.extractor.repository.InvoiceRepository;
import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Sends PDF text to Claude with a "save_invoice" tool defined via BetaToolRunner.
 *
 * KEY DESIGN — Claude acts as an agent:
 *   Claude receives the raw invoice text, reasons about the content, and
 *   *calls* the save_invoice tool with extracted data. The BetaToolRunner
 *   automatically deserializes Claude's JSON arguments into SaveInvoiceTool,
 *   calls get(), which saves the record to MongoDB, and sends the result
 *   back to Claude — all without us writing the agentic loop manually.
 *
 * ANTHROPIC_API_KEY is read from the environment by AnthropicOkHttpClient.fromEnv().
 * It must never appear in any config file.
 */
@Service
public class ClaudeInvoiceService {

    private static final Logger log = LoggerFactory.getLogger(ClaudeInvoiceService.class);

    // Static references for SaveInvoiceTool.get() — the BetaToolRunner instantiates
    // tool classes directly via reflection, so Spring cannot inject into them.
    // Using AtomicReference is safe: Spring Batch processes one file at a time (chunk=1),
    // and virtual threads don't parallelize items within a single step.
    private static final AtomicReference<InvoiceRepository> REPO_REF    = new AtomicReference<>();
    private static final AtomicReference<String>            CURRENT_FILE = new AtomicReference<>();
    private static final AtomicReference<Invoice>           LAST_SAVED   = new AtomicReference<>();

    private final AppProperties props;
    private final InvoiceRepository invoiceRepository;
    private AnthropicClient client;

    public ClaudeInvoiceService(AppProperties props, InvoiceRepository invoiceRepository) {
        this.props = props;
        this.invoiceRepository = invoiceRepository;
    }

    @PostConstruct
    void init() {
        // fromEnv() reads ANTHROPIC_API_KEY — fails fast at startup if the var is absent
        this.client = AnthropicOkHttpClient.fromEnv();
        REPO_REF.set(invoiceRepository);
        log.info("Anthropic client initialised (model={})", props.claude().model());
    }

    /**
     * Sends the raw PDF text to Claude with adaptive thinking enabled.
     * Claude extracts invoice data, then calls save_invoice (handled by
     * SaveInvoiceTool.get()) to persist the record in MongoDB.
     *
     * @param pdfText  raw text extracted from the PDF by PDFBox
     * @param fileName original filename — stored as an audit field on the Invoice
     * @return the saved Invoice document, or null if Claude did not call the tool
     */
    public Invoice extractAndSave(String pdfText, String fileName) {
        log.debug("Sending '{}' to Claude ({} chars)", fileName, pdfText.length());

        CURRENT_FILE.set(fileName);
        LAST_SAVED.set(null);

        // BetaToolRunner handles the full agentic loop:
        //   1. Sends our message to Claude with the tool schema
        //   2. When Claude calls save_invoice, deserializes the JSON arguments
        //      into SaveInvoiceTool fields, calls get(), sends the result back
        //   3. Loops until Claude's stop_reason is "end_turn"
        // 'var' avoids needing to import the internal BetaToolRunner/BetaMessage types.
        var toolRunner = client.beta().messages().toolRunner(
                MessageCreateParams.builder()
                        .model(props.claude().model())
                        .maxTokens(props.claude().maxTokens())
                        .addTool(SaveInvoiceTool.class) // Registers the tool and its JSON schema with Claude
                        .addUserMessage(buildPrompt(pdfText, fileName))
                        .build());

        for (var message : toolRunner) {
            // Observe each message as it streams through the loop.
            // Actual tool execution happens inside SaveInvoiceTool.get().
            log.debug("Claude turn: role={}", message._role());
        }

        Invoice saved = LAST_SAVED.get();
        if (saved == null) {
            log.warn("Claude did not call save_invoice for '{}' — check prompt or model response", fileName);
        }
        return saved;
    }

    private String buildPrompt(String pdfText, String fileName) {
        return """
                You are an expert invoice data extractor.

                Extract all available invoice information from the document below
                and call the save_invoice tool with the extracted data.

                Rules:
                - Only include fields that are explicitly present in the document.
                - Dates must be in YYYY-MM-DD format.
                - Amounts are plain numbers without currency symbols, e.g. 1234.56
                - Call save_invoice exactly once.

                File: %s

                --- BEGIN DOCUMENT ---
                %s
                --- END DOCUMENT ---
                """.formatted(fileName, pdfText);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Tool definition — the BetaToolRunner generates the JSON schema from the
    // @JsonClassDescription / @JsonPropertyDescription annotations below, then
    // populates public fields from Claude's JSON arguments before calling get().
    // ─────────────────────────────────────────────────────────────────────────

    @JsonClassDescription("Save the extracted invoice data to the database")
    public static class SaveInvoiceTool implements Supplier<String> {

        @JsonPropertyDescription("Invoice number or ID from the document")
        public String invoiceNumber;

        @JsonPropertyDescription("Invoice date in YYYY-MM-DD format")
        public String invoiceDate;

        @JsonPropertyDescription("Payment due date in YYYY-MM-DD format")
        public String dueDate;

        @JsonPropertyDescription("ISO 4217 currency code, e.g. USD, EUR")
        public String currency;

        @JsonPropertyDescription("Subtotal before tax")
        public Double subtotal;

        @JsonPropertyDescription("Total tax amount in the invoice currency")
        public Double taxAmount;

        @JsonPropertyDescription("Tax rate as a percentage, e.g. 21 for 21%")
        public Double taxRate;

        @JsonPropertyDescription("Grand total amount due")
        public Double total;

        @JsonPropertyDescription("Payment terms, e.g. Net 30, Due on receipt")
        public String paymentTerms;

        @JsonPropertyDescription("Any additional notes or memo from the invoice")
        public String notes;

        @JsonPropertyDescription("The company or individual issuing the invoice")
        public PartyDto vendor;

        @JsonPropertyDescription("The company or individual being billed")
        public PartyDto customer;

        @JsonPropertyDescription("Individual line items on the invoice")
        public List<LineItemDto> lineItems;

        @Override
        public String get() {
            InvoiceRepository repo = REPO_REF.get();
            String fileName       = CURRENT_FILE.get();

            Invoice invoice = new Invoice();
            invoice.setSourceFile(fileName);
            invoice.setProcessedAt(LocalDateTime.now());
            invoice.setInvoiceNumber(invoiceNumber);
            invoice.setCurrency(currency);
            invoice.setPaymentTerms(paymentTerms);
            invoice.setNotes(notes);

            if (invoiceDate != null) invoice.setInvoiceDate(LocalDate.parse(invoiceDate));
            if (dueDate     != null) invoice.setDueDate(LocalDate.parse(dueDate));
            if (subtotal    != null) invoice.setSubtotal(BigDecimal.valueOf(subtotal));
            if (taxAmount   != null) invoice.setTaxAmount(BigDecimal.valueOf(taxAmount));
            if (taxRate     != null) invoice.setTaxRate(BigDecimal.valueOf(taxRate));
            if (total       != null) invoice.setTotal(BigDecimal.valueOf(total));

            if (vendor != null) {
                invoice.setVendor(new Party(vendor.name, vendor.address, vendor.email, vendor.phone, vendor.taxId));
            }
            if (customer != null) {
                invoice.setCustomer(new Party(customer.name, customer.address, customer.email, customer.phone, customer.taxId));
            }
            if (lineItems != null) {
                invoice.setLineItems(lineItems.stream()
                        .map(i -> new LineItem(
                                i.description,
                                i.quantity,
                                i.unitPrice  != null ? BigDecimal.valueOf(i.unitPrice)  : null,
                                i.totalPrice != null ? BigDecimal.valueOf(i.totalPrice) : null,
                                i.unit))
                        .toList());
            }

            Invoice saved = repo.save(invoice);
            LAST_SAVED.set(saved);
            log.info("Invoice saved to MongoDB: id={} invoiceNumber={}", saved.getId(), saved.getInvoiceNumber());
            return "Invoice saved successfully. MongoDB id=" + saved.getId();
        }
    }

    @JsonClassDescription("A party on an invoice — vendor or customer")
    public static class PartyDto {
        @JsonPropertyDescription("Name of the company or person") public String name;
        @JsonPropertyDescription("Full mailing address")          public String address;
        @JsonPropertyDescription("Email address")                  public String email;
        @JsonPropertyDescription("Phone number")                   public String phone;
        @JsonPropertyDescription("VAT number, EIN, or similar tax identifier") public String taxId;
    }

    @JsonClassDescription("A line item on the invoice")
    public static class LineItemDto {
        @JsonPropertyDescription("Description of the product or service") public String description;
        @JsonPropertyDescription("Quantity ordered")                       public Double quantity;
        @JsonPropertyDescription("Price per unit")                         public Double unitPrice;
        @JsonPropertyDescription("Total price for this line")              public Double totalPrice;
        @JsonPropertyDescription("Unit of measure, e.g. hrs, pcs, kg")    public String unit;
    }
}
