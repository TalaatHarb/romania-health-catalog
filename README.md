# romania-health-catalog
A way to browse the health catalog information published by Romania health authorities every month in a human readable way instead of XML

Goal: Practice acceptance-test-driven development on a realistic full-stack project — deliberately more than a CRUD app that AI can generate quickly.
The acceptance tests (Gherkin + Selenium + Cucumber) are written early and drive the implementation.

Background: The Romanian government publishes XML files containing large catalogs of information (see https://www.casmb.ro/casmb_nomenclatoare_siui.php (https://www.casmb.ro/casmb_nomenclatoare_siui.php)). Files are named like NomenclatoareFarmacii_xxxxxxxx.xml.zip. A sample file with a small amount of data is provided inside the BDD project for use in tests until you can work with the full official file.
Task: Given the contents of such a file, develop a full-stack application for exploring the information it contains. The application must at least allow:
- Uploading a file — the XML root element carries an attribute such as issueDate="2024-03-01T13:22:46" which identifies the XML file version.
- Listing already uploaded versions/files.
- Searching a specific version for information in a paginated way — at minimum, code and name/description must be shown as search results for drugs; you may also implement other object types present in the XML file.
- Viewing detailed information of an item (at minimum, drugs).
Technical constraints.
•	Database: in-memory/in-file database locally (H2, MapDB, …) or a free hosted database (PostgreSQL or any other, including NoSQL).
•	No restrictions on implementation technology.
•	Use Selenium and Cucumber to write e2e tests for the application; the e2e suite must upload the sample file (provided with the question, or created by trimming data from the official Romanian government file).
Guided details (expected architecture and practices).
•	Use DTOs for the APIs, mapped to database Entities — prefer automatic mapping (e.g. MapStruct, ModelMapper) over hand-written mappers.
•	Use a layered architecture: controllers call services/facades for business functionality, which access the database through repositories.
•	Ensure CORS is configured correctly so the frontend can call the backend without issues.
•	Apply best practices for the frontend, the backend, and the e2e tests alike.

Sample e2e Gherkin tests (starting point — extend as appropriate):
Feature: Romania Home page scenarios

  @Home @Versions
  Scenario: Available versions
    Given I am on Catalog 'Home' page
    When Looking into the list of available versions
    Then I find the list of available versions

  @Home @Import
  Scenario: Import new catalog
    Given I am on Catalog 'Home' page
    When I import new catalog with issue date '2024 - 3'
    Then I confirm '2024 - 3' gets added to the top of the list of available catalogs

  @Home @Search @Drugs
  Scenario: Search for a drug
    Given I am on Catalog 'Home' page
    When I search for 'NUTRIFLEX'
    Then I confirm at least 1 result
    And I can open drug search result

Deliverable: Public repository containing the full application (frontend + backend), the e2e test suite, and a README covering setup, database choice, architecture decisions, and how to run the app and the e2e suite.

## Implementation

### Modules
| Module | Stack | Purpose |
| --- | --- | --- |
| `romania-health-catalog-be` | Java 25, Spring Boot 4, Spring Data JPA, H2 (file), MapStruct | REST API, XML parsing and persistence |
| `romania-health-catalog-fe` | React 18, TypeScript, Vite, Bootstrap 5, Jest | Single page application |
| `romania-health-catalog-bdd` | Cucumber, Selenium, JUnit 5 | End-to-end acceptance tests |

### Every catalog object is stored and searchable
Uploading a catalog persists **all** object types found in the XML, not only drugs: countries, districts, cities,
streets, physicians, specialities, insurance houses, health departments, active substances, ATC codes, ICD-10
diagnostics, NHP programs, co-payment lists, holidays, business rules and more (see `CatalogItemType`).

In the UI, next to the version selector, the **Search in** dropdown lets you choose what to search. Each entry shows
how many objects of that type the selected version contains; empty types are disabled. Results are paginated and
selecting one shows all of its properties.

### Design decisions
- **Drugs keep a dedicated table** (`DrugEntity`) and endpoints because they have rich, typed details (prices, flags,
  validity) and existing consumers.
- **All other objects use one generic table** (`CatalogItemEntity`: type, code, name and a JSON `details` column).
  The `CatalogItemType` enum is the single registry that maps each XML collection to a label and to the properties
  used as code and name. Supporting a new XML type takes one enum constant, with no new entity, repository or
  endpoint.
- Re-uploading a version replaces its generic items (inside a single transaction) instead of duplicating them.
  Inserts are JDBC-batched (`hibernate.jdbc.batch_size`).
- Searches are case-insensitive and match the name **or** the code.
- Drug search is backed by the composite index `idx_drug_search (version_id, valid_to, name, code)`. A `LIKE '%term%'`
  can't seek into a B-tree, but the index restricts the scan to the active drugs of one version and evaluates the
  match on compact index entries instead of full rows. With ~870k drugs this takes a search from ~3.6s to ~0.3s.
  Very broad terms (e.g. a single letter) still scan all active drugs of the version. Hibernate (`ddl-auto: update`)
  creates the index automatically on existing databases.
- Item search is backed by `idx_catalog_item_search (version_id, type, name, code)`. The search query orders by the
  constant `version_id, type` before the requested `name` sort, so pages are read in index order instead of sorting
  every item of the type (first page of a 364k-item type: ~22s → ~0.4s). The superseded
  `idx_catalog_item_version_type` index is dropped at startup (`SchemaMaintenance`), since Hibernate never drops
  indexes and the database would keep choosing it.
- Search counts and the item-type counts use `count(*)`, which is answered from the indexes (a derived `count(id)` has
  to read every matching row). The contains pattern is built in Java (`SearchPatterns`) and bound as a single
  parameter, so the database doesn't rebuild it for every scanned row.

### REST API (base path `/backend/api/v1`)
| Method | Path | Description |
| --- | --- | --- |
| GET | `/versions` | Uploaded versions |
| POST | `/versions` | Upload a catalog (`multipart/form-data`, field `file`, `.xml` or `.zip`); requires the upload secret |
| POST | `/versions/from-url` | Download and import an XML or ZIP catalog; form field `url`, same upload secret header/parameter |
| POST | `/imports` | Start a background file import (`multipart/form-data`, field `file`); requires the `uploadSecret` header; returns `202` with a job ID |
| POST | `/imports/from-url` | Start a background URL import (form field `url`); requires the `uploadSecret` header; returns `202` with a job ID |
| GET | `/imports/{id}` | Read import status and the resulting version or error; requires the `uploadSecret` header |
| POST | `/protocol-imports` | Start a global PDF protocol replacement (JSON request); requires the `uploadSecret` header; returns `202` with a job ID |
| GET | `/protocol-imports/{id}` | Read protocol job status, processing phase, counts or failure; requires the `uploadSecret` header |
| GET | `/protocol-imports/{id}/result` | Download the successful extraction JSON, including review candidates and issues; requires the `uploadSecret` header |
| GET | `/protocols/sources` | Current global protocol dataset metadata and source PDF URLs, or `installed: false` |
| GET | `/versions/{versionId}/drugs?searchTerm=&page=&size=&sort=` | Search active drugs by name or code |
| GET | `/drugs?searchTerm=&page=&size=&sort=` | Search active drugs in the latest version |
| GET | `/drugs/{drugId}` | Drug details |
| GET | `/drugs/{drugId}/details` | Additional restrictions, pricing, insurance/copayment lists and therapeutic protocols |
| GET | `/versions/{versionId}/item-types` | Searchable object types with their counts for a version |
| GET | `/versions/{versionId}/items?type=CITY&searchTerm=&page=&size=&sort=` | Search objects of a type by name or code |
| GET | `/items?type=CITY&searchTerm=&page=&size=&sort=` | Search objects of a type in the latest version |
| GET | `/items/{itemId}` | Object details |

The latest-version search endpoints select the version with the newest issue date and return `404` if no version is available. Use `/drugs` rather than `/items` for the `DRUG` type.

OpenAPI docs: `http://localhost:8080/backend/swagger-ui/index.html`.

Additional drug details use the catalog's numeric `isNarcotic` flag: positive values (including `1` and `2`)
are restricted/narcotic, while `0` or a missing flag is not. Classification follows the selected catalog record,
not a guess based on its brand name. Insurance/copayment entries remove exact duplicates while preserving
insertion order and entries with different sources, dates, pricing or other details. The JSON `insurance`
field remains an array.

### Global therapeutic protocol updates

Choose **Set drug protocols** in the UI. Supply the upload secret, an already-imported **pharmacy**
catalog version, its effective date, the protocol index URL, and all full-protocol PDF URLs from
[CNAS](https://cnas.ro/protocoale-terapeutice/). Full-PDF links can be pasted as separate lines or a
paragraph. The application does not persist the secret in local/session storage or send it in a URL.
PDF source URLs become public attribution links; do not include private access tokens in them.

The request body for `POST /protocol-imports` is:

```json
{
  "catalogVersionId": "<UUID from GET /versions>",
  "catalogDate": "2026-12-01",
  "indexUrl": "https://cnas.ro/wp-content/uploads/2026/10/lista-protocoalelor-terapeutice-OCT-2026-TOATE.pdf",
  "detailUrls": [
    "https://cnas.ro/wp-content/uploads/2026/10/A-C_2026.pdf",
    "https://cnas.ro/wp-content/uploads/2026/10/D-L_2026.pdf",
    "https://cnas.ro/wp-content/uploads/2026/10/M-V_2026.pdf"
  ]
}
```

Submission returns promptly with a `RUNNING` job. The worker downloads to a private temporary folder,
reads DCI/ATC and reimbursement fields from the selected database catalog in bounded pages, and runs
the Java extractor without exporting an XML catalog. The indexed catalog-item pagination added for this
may take time and database space to build on the first startup after upgrading. The supplied effective date
determines reimbursement-package availability, not clinical protocol coverage. Include **all** detailed PDF
volumes: missing chapters are reported as
review issues, not filled with old mappings.

Only confirmed mappings are installed. Protocol records, indexed full-substance associations,
source metadata and successful job status commit **in one transaction**. All old global mappings are
replaced, including protocols omitted by the new input. Download/parse/save failures preserve the last
committed dataset. The JSON report also retains uncertain candidates and extraction issues for review.
It is one JSON object, not legacy JSONL.

Drug-detail responses use the current **global** dataset across catalog versions. Lookup uses the
canonical full active-substance identity (including whole, order-independent combinations), not an
ATC-only guess or an ATC-looking protocol identifier. Shared ATCs do not attach unrelated substances;
an unambiguous, drug-specific reimbursement `hgDci` takes precedence over noisy or generic
`Drug.activeSubstance` labels such as `COMBINATII`. Conflicting reimbursement DCIs are logged and are
not combined into speculative mappings.
Historical ATC changes do not prevent the same substance finding its current protocols. A substance
may have multiple protocols, and each protocol may cover multiple substances. Version-local XML
protocols remain a compatibility fallback **only until the first successful global update**.

The drug view links to the detailed PDF's substance-evidence page and the index page. The footer links
to the [CASMB catalog source](https://www.casmb.ro/casmb_nomenclatoare_siui.php),
the CNAS protocol page and the installed PDFs. Mappings are heuristic associations, not independently
validated prescribing advice; verify clinical criteria in the official sources.

The UI polls every two seconds, refreshes the selected drug after a successful update, and lets the
user download the JSON report. Closing the dialog does not cancel the server job; reopening shows its
progress. A status-check error offers **Resume monitoring** for the same job rather than another
replacement. After a page reload, retain the displayed import ID to check the authenticated status API.

Jobs are durable and limited to one concurrent protocol import per backend instance. Interrupted jobs
are marked failed on restart. Like catalog imports, this requires the single-instance `Recreate`
deployment. Protocol and catalog imports have separate bounded workers. PDF downloads share the catalog
host allowlist and redirect checks, allow at most eight detail URLs, and have a 100 MiB limit and
five-minute download budget per PDF. Staged files are removed after success or failure.
The JSON submission is authenticated before deserialization and limited to 128 KiB; oversized requests
return `413`. Only `application/json` submissions are accepted.

### Protocol PDF processing (Java service)

`ProtocolExtractionService` processes already-staged local files: a four-column protocol index PDF,
one or more full-protocol PDFs, and a pharmacy catalog XML/ZIP used to resolve DCI names to ATCs.
`ProtocolExtractionRequest` supplies each PDF's original HTTPS URL for attribution and the catalog's
effective date for reimbursement validity. This processing service itself does not download or persist;
`ProtocolImportService` and `ProtocolDataService` provide the asynchronous staging and replacement flow.

The processor reads the index first, then supplements it with full chapter titles, affirmative treatment
statements, drug subheadings and ruled drug-column tables, including adjacent-page continuations.
Chapter boundaries replace the experimental 35-page limit. A unique DCI-only chapter title can locate
a chapter missing its protocol-code heading; that inference is reported as an issue.

Substance identity takes precedence over ATC-looking protocol identifiers, which may contain obsolete
ATCs or identify a different medicine. Current reimbursement DCI associations are preferred to historical
`Drug` associations. Fixed combinations are matched as whole combinations, independently of component
order; separate-drug treatment regimens retain their individual mappings. Hierarchical program matching
handles `P4` / `4.A`. Near-exact, unique DCI spelling corrections are explicitly reported.

The returned `ProtocolExtractionDto` is a global, reviewable document:
- `protocols` retain the index's `code`, `description`, `list` and `mfPrescription`;
  `atcCode` aggregates **confirmed** ATCs for compatibility with the reference's naming.
- `mappings` contain each active substance, ATC and evidence with the original PDF URL/page/text.
  `currentlyReimbursed` describes valid packages in the index's reimbursement context; it does not
  decide clinical protocol coverage.
- `candidates` hold ambiguous, historical-only or adjunctive matches rather than silently importing them.
  `issues` identify unresolved protocols, missing chapters and spelling/boundary inferences.

Call `process(request)`, then `writeJson(result, outputPath)` to export one UTF-8 JSON document. The
output is an object containing a `protocols` array and review metadata, **not** the legacy JSONL format.
Export stages a complete document and refuses to replace an existing file. No benchmark data is required
by the processor, and the user reference is never read or modified during extraction.

XML is streamed with a 2 GiB decompressed limit, without external entities/DTDs; ZIP inputs must have
exactly one XML entry. PDFs use disk-backed PDFBox stream caches and are bounded to 100 MiB / 10,000
pages per file. This initial implementation requires selectable text, ruled index tables and unrotated
pages; unsupported inputs fail explicitly. These are heuristics, not independently validated clinical
decisions: review the linked official PDFs before using the mappings.

Focused tests: `mvn "-Dtest=ProtocolExtractionServiceTest" test` in the backend module. An opt-in
October-2026 real-source regression also produces JSON without bundling large PDFs in the repository:

```powershell
mvn "-Dtest=ProtocolExtractionRealPdfIT" `
  "-Dprotocol.index=D:\data\index.pdf" `
  "-Dprotocol.detail-a=D:\data\A-C_2026.pdf" `
  "-Dprotocol.detail-d=D:\data\D-L_2026.pdf" `
  "-Dprotocol.detail-m=D:\data\M-V_2026.pdf" `
  "-Dprotocol.catalog=D:\data\catalog.zip" `
  "-Dprotocol.catalog-date=2026-12-01" `
  "-Dprotocol.output=D:\data\protocols.json" test
```

Optional `protocol.reference` points to a legacy JSONL file for comparison only.
Optional `protocol.atc-history` points to the research audit JSON's `atcAlterations` list to report a
separate WHO-normalized comparison. Neither changes extracted mappings or the reference.

### Upload secret
Uploads are only accepted with the upload secret, sent as the `uploadSecret` header or the `uploadSecret` query
parameter. If both are sent, the header wins. A missing or wrong secret gets a `403` problem response
("Missing or invalid upload secret") and nothing is stored.

- The default secret is `UPLOAD_SECREET`. Override it with the `UPLOAD_SECRET` environment variable
  (property `health-catalog.upload-secret`). **Always override it in production.** An empty value disables uploads.
- The FE upload dialog has an "Upload secret" field pre-filled with the default. The real secret is never put
  into the FE bundle.

```shell
curl -H "uploadSecret: UPLOAD_SECREET" -F "file=@catalog.zip" http://localhost:8080/backend/api/v1/versions
```

### Import from a URL
Choose **URL** in the upload dialog, enter an HTTPS catalog link and the upload secret. The backend downloads
and processes the document, so the browser sends only the URL, not the file. Both file and URL imports in the
UI use background jobs: submission returns `202` promptly and the UI polls the authenticated status endpoint
every two seconds. A `RUNNING` job becomes `SUCCEEDED` only after the catalog transaction commits, with its
version in `version`; `FAILED` jobs include an `error`. Keep the dialog open to see the result. If checking
status fails, the import may still finish; check available versions before retrying.

Job statuses are stored in the database. Only one background import runs at a time; concurrent submissions
return `409` rather than queueing memory-heavy imports. Uploaded files are staged before the request ends
and removed after processing. On restart, unfinished jobs are marked failed with an interruption message.
Run a single backend instance; the Kubernetes deployment uses `Recreate` to avoid overlapping workers during
updates. The original `/versions` POST endpoints remain synchronous for compatibility and are still subject
to request/proxy timeouts; use `/imports` for large catalogs.

Drug details group copayment records by list, percentage and source (drug or active substance).
Expand a group to inspect its distinct validity periods and conditions/pricing, newest first. Historical
records are preserved rather than presented as repeated, apparently current coverage.

`CATALOG_IMPORT_ALLOWED_HOSTS` is a comma-separated list of exact download hostnames, defaulting to
`www.casmb.ro,casmb.ro,www.cnas.ro,cnas.ro`. Only HTTPS on port 443 is accepted, without embedded credentials or fragments.
Every redirect is checked against the same allowlist (at most five redirects). Downloads are limited to
50 MiB, with a 10-second connect timeout, 30-second read timeout, and a two-minute download budget checked
between reads/redirects. Uncompressed XML is limited to 2 GiB. Temporary download files are deleted after
processing. XML is parsed directly from a stream for both URL and file imports, but the parsed catalog still
occupies heap memory. On the legacy synchronous endpoints, download failures return a `502` problem response
and invalid hosts and size limits return `400`; background imports report these in the job's `FAILED` status.
A missing or invalid secret returns `403` before any download.

```shell
curl -H "uploadSecret: UPLOAD_SECREET" --data-urlencode "url=https://www.casmb.ro/catalog.zip" http://localhost:8080/backend/api/v1/versions/from-url
```

### Running locally
```shell
# backend (http://localhost:8080/backend), H2 database stored in ./db
cd romania-health-catalog-be
mvn spring-boot:run

# backend on PostgreSQL instead of H2
$env:SPRING_PROFILES_ACTIVE="postgres"
$env:DB_URL="jdbc:postgresql://localhost:5432/health_catalog?reWriteBatchedInserts=true"  # default
$env:DB_USERNAME="health_catalog"; $env:DB_PASSWORD="health_catalog"                     # defaults
mvn spring-boot:run

# frontend (http://localhost:5173)
cd romania-health-catalog-fe
npm install
npm run dev

# e2e tests (needs the backend, the frontend and Chrome)
cd romania-health-catalog-bdd
mvn test                                   # up to 4 browsers in parallel
mvn test "-Dbdd.parallelism=1"             # one scenario at a time
mvn test "-Dbrowser=firefox" "-Dsite.url=http://localhost:5173"
```

H2 is the default database for local runs, and the integration tests always use an in-memory H2. The `postgres`
profile (`application-postgres.yml`) switches to PostgreSQL. The database has to exist already; Hibernate creates
and updates the tables and indexes (`ddl-auto: update`). The queries are plain JPQL, so nothing is
database-specific.

The API answers CORS requests itself, allowing the origins in `CORS_ALLOWED_ORIGINS` (comma separated, patterns
allowed). The default `*` allows any origin, for the Vite dev server and the e2e tests.

### Docker images
```shell
docker build -t rhc-be romania-health-catalog-be
docker build -t rhc-fe romania-health-catalog-fe

docker run -p 8080:8080 -e UPLOAD_SECRET=my-secret rhc-be       # H2 in /app/db, add -e SPRING_PROFILES_ACTIVE=postgres -e DB_URL=... for PostgreSQL
docker run -p 5173:8080 -e API_URL=http://localhost:8080 rhc-fe  # API_URL is written to env-config.js on start
```

The FE image runs `env.sh` before nginx starts. For every key in `.env` it uses the environment variable of the
same name if it's set, otherwise the `.env` value, and writes the result to `env-config.js` (`window._env_`).

### Releases
Pushing a `v*` tag runs `.github/workflows/release.yml`, which:

1. runs the BE and FE tests;
2. publishes multi-arch (amd64/arm64) images to `ghcr.io/<owner>/romania-health-catalog-be` and
   `ghcr.io/<owner>/romania-health-catalog-fe`, tagged `1.2.0`, `1.2`, `1` and `latest`;
3. creates a GitHub release.

Pre-release tags such as `v1.3.0-rc.1` only get their own version tag.
```shell
git tag v1.0.0 && git push origin v1.0.0
```

### Kubernetes
`infrastructure/k8s` deploys the app with PostgreSQL behind ingress-nginx and cert-manager, on
https://rhc.talaatharb.net (FE) and https://rhc-api.talaatharb.net (BE). See
[infrastructure/k8s/README.md](infrastructure/k8s/README.md).

The search scenarios import the sample catalog themselves if it isn't available yet, so any scenario can run on
its own and in any order.
