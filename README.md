# Data Extractor Monolith

An AI-powered batch job that reads PDF invoices from a directory, uses **Claude** to extract structured data via **tool use (function calling)**, and stores the results in **MongoDB**.

## What makes this interesting

- **Claude acts as an agent**: Claude doesn't just return JSON — it *calls* a `save_invoice` tool. Our code handles the tool call by saving the record to MongoDB. This demonstrates the MCP / function-calling pattern where AI takes real actions.
- **Adaptive thinking**: Claude uses `thinking: {type: "adaptive"}` so it can reason through ambiguous or poorly formatted invoices before committing to an extraction.
- **Spring Batch** gives the job restart/retry semantics: if the job crashes mid-run, it resumes from where it left off. Already-processed files are skipped.
- **MongoDB** is schema-flexible — different vendors use different invoice fields, and nested line items are natural document arrays. No DDL migrations needed as the extraction schema evolves.
- **Java 25**: records, text blocks, pattern matching, virtual threads.

## Architecture

```
input/ (PDFs)
    │
    ▼
PdfFileReader           ← Spring Batch ItemReader; scans directory
    │
    ▼
InvoiceProcessor        ← extracts text with PDFBox; sends to Claude
    │
    ▼
ClaudeInvoiceService    ← calls Claude API with save_invoice tool definition
    │                      Claude extracts data → calls save_invoice
    ▼
InvoiceRepository       ← Spring Data MongoDB; saves the Invoice document
    │
    ▼
InvoiceFileWriter       ← moves PDF to processed/ or failed/
```

## Prerequisites

| Requirement | Version |
|---|---|
| Java | 25 |
| Maven | 3.9+ |
| MongoDB | 7.x (local) |
| Anthropic API key | — |

### Install MongoDB locally (macOS)

```bash
brew tap mongodb/brew
brew install mongodb-community
brew services start mongodb-community
```

## Environment variables

These **must** be set before running. Never put secrets in `application.yml`.

| Variable | Required | Example | Purpose |
|---|---|---|---|
| `ANTHROPIC_API_KEY` | **Yes** | `sk-ant-...` | Claude API authentication |
| `MONGODB_URI` | No | `mongodb://localhost:27017` | Defaults to localhost |
| `INPUT_DIR` | No | `/data/invoices` | Defaults to `./input` |
| `PROCESSED_DIR` | No | `/data/done` | Defaults to `./processed` |
| `FAILED_DIR` | No | `/data/errors` | Defaults to `./failed` |

### Setting variables (shell)

```bash
export ANTHROPIC_API_KEY=sk-ant-...
export MONGODB_URI=mongodb://localhost:27017
```

Or use a `.env` file (not committed — see `.gitignore`):

```bash
# .env
ANTHROPIC_API_KEY=sk-ant-...
MONGODB_URI=mongodb://localhost:27017
```

Then source it: `source .env` or use [`direnv`](https://direnv.net/).

## Running

```bash
# Build
mvn clean package -DskipTests

# Place PDFs in the input directory
cp my-invoice.pdf input/

# Run
java --enable-preview -jar target/data-extractor-monolith-1.0.0-SNAPSHOT.jar
```

The job exits automatically when all files are processed.

## Viewing results

```js
// In mongosh
use invoice_db
db.invoices.find().pretty()
db.invoices.countDocuments()

// Find by invoice number
db.invoices.findOne({ invoiceNumber: "INV-2024-001" })
```

## What Claude extracts

From each invoice PDF, Claude populates these fields (where present):

- `invoiceNumber`, `invoiceDate`, `dueDate`
- `vendor` — name, address, email, phone, tax ID
- `customer` — same fields
- `lineItems[]` — description, quantity, unit, unitPrice, totalPrice
- `subtotal`, `taxRate`, `taxAmount`, `total`, `currency`
- `paymentTerms`, `notes`

Claude is instructed to omit fields that are genuinely absent from the document, so the stored document accurately reflects the source.

## Re-running

Re-running the job is safe — already-processed files are detected by `sourceFile` lookup in MongoDB and skipped. To reprocess a file, delete its record from MongoDB and move the PDF back to `input/`.

## Extending to other document types

The extractor is not invoice-specific at the architecture level. To extract data from a different document type:

1. Add a new document model in `com.extractor.model`
2. Update `ClaudeInvoiceService` with a new tool definition and prompt
3. Add a new repository in `com.extractor.repository`

The batch infrastructure (reader, writer, job config) stays the same.

## Key dependencies

| Library | Version | Why |
|---|---|---|
| `anthropic-java` | 2.34.0 | Official Anthropic SDK — tool use, adaptive thinking |
| `spring-batch` | (via Boot 3.4.1) | Job/step orchestration, restart semantics |
| `spring-data-mongodb` | (via Boot 3.4.1) | Document persistence |
| `pdfbox` | 3.0.3 | PDF text extraction |
| `h2` | (via Boot) | In-memory DB for Spring Batch metadata only |
