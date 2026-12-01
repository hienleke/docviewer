# Mock services audit

Audit only. No production source, test, Compose, or dependency file was changed.

The prompt’s example ports and JSON were not used as the contract. The paths and fields below are what the adapters call today.

## Findings

### There is no `application.yml`

Runtime configuration is `src/main/resources/application.properties`. Tests override it with `src/test/resources/application.properties`.

### PostgreSQL is already in Compose

`compose.yaml` defines one service, `postgres`, using `postgres:16-alpine`. It publishes `5432`, creates database `docviewer` with user and password `docviewer`, and health-checks with `pg_isready`. `docker compose up -d` already starts that database. There is no `docker-compose.yml`. Adding a second Compose file would leave `docker compose up -d` on the existing file.

The application defaults match that database:

```properties
spring.datasource.url=${DOCVIEWER_DB_URL:jdbc:postgresql://localhost:5432/docviewer}
spring.datasource.username=${DOCVIEWER_DB_USERNAME:docviewer}
spring.datasource.password=${DOCVIEWER_DB_PASSWORD:docviewer}
```

Automated tests do not use this container. They use Testcontainers through `jdbc:tc:postgresql:16-alpine:///docviewer`.

### Sales and Service are not in Compose

Nothing in the repository starts a Sales or Service process. README states that explicitly.

### Adapter contract

Both calls are synchronous HTTP GET through a dedicated `RestClient`. No authentication header is sent. The base URL comes from configuration. The path is relative.

| Source | Client | Method and path | Base URL property | Current default |
| --- | --- | --- | --- | --- |
| Sales | `SalesDocumentClient` | `GET /vehicles/{vin}/documents` | `docviewer.sales.base-url` | `http://localhost:8081` |
| Service | `ServiceDocumentClient` | `GET /vehicles/{vin}/repair-orders` | `docviewer.service.base-url` | `http://localhost:8082` |

`SalesDocumentAdapter` reads only `salesDocuments[]` and maps:

| JSON field | Domain `Document` field |
| --- | --- |
| `documentId` | `id` |
| `title` | `name` |
| `documentType` | `type` |
| `createdAt` | `createdAt` (`Instant`, ISO-8601) |
| `externalReference` | `reference` |

It sets `source` to `SALES`. A `source` field in the payload is ignored.

`ServiceDocumentAdapter` reads only `repairOrders[]` and maps:

| JSON field | Domain `Document` field |
| --- | --- |
| `orderId` | `id` |
| `description` | `name` |
| `category` | `type` |
| `openedAt` | `createdAt` (`Instant`, ISO-8601) |
| `documentKey` | `reference` |

It sets `source` to `SERVICE`.

Required body rules already enforced by the adapters:

- HTTP 200 and a JSON object with the list above is success. An empty list is success with no documents.
- HTTP 404 and every other non-2xx status fail that source only.
- A body that is not the expected object, a null list, a blank required field, or more than 100 items fails that source.
- The two calls run in parallel. One failure still returns the other source. Both non-success outcomes become aggregation `FAILED`, which the API returns as HTTP 502.

### Timeouts that a demo must respect

`application.properties` currently sets:

```properties
docviewer.external.connect-timeout=3s
docviewer.external.response-timeout=5s
```

`SearchDocumentsService.AGGREGATION_DEADLINE` is a fixed 3 seconds. A mock that delays its body can be marked `TIMED_OUT` by that deadline before the 5 second read timeout. A demo failure should be an HTTP error, not a sleep.

`docs/external-api-contracts.md` still describes 1 second and 2 second defaults. That document is older than the current properties file. This task should not rewrite it.

### Environment variables are documented but not wired

README says `DOCVIEWER_SALES_BASE_URL` and `DOCVIEWER_SERVICE_BASE_URL` override the base URLs. `application.properties` assigns the two URLs as literals. Those variables currently do nothing. The database variables do use the `${VAR:default}` form.

### WireMock already exists, only inside tests

`pom.xml` has `org.wiremock:wiremock-standalone:3.13.1` with `test` scope. `ExternalDocumentAdapterTest` starts one in-process `WireMockServer` on a dynamic port and points both base URLs at it. That test covers success, empty lists, malformed JSON, HTTP errors, connection reset, and a delayed response. It must stay. The Docker mocks are a manual demo, not a replacement, and they need no new Maven dependency.

## Proposed implementation

Extend `compose.yaml`. Do not add `docker-compose.yml`. `docker compose up -d` then starts PostgreSQL plus two WireMock containers.

| Container | Image | Host port | Container port | Mappings |
| --- | --- | --- | --- | --- |
| `sales-mock` | `wiremock/wiremock:3.13.1` | 9091 | 8080 | `mock-services/sales/mappings` |
| `service-mock` | `wiremock/wiremock:3.13.1` | 9092 | 8080 | `mock-services/service/mappings` |

The image tag matches the test dependency. Each container is independent. PostgreSQL, its port, credentials, and health check stay as they are.

WireMock 3.13 serves `GET /__admin/health`. Each service gets a health check against that path inside the container. Phase C confirms the image can run that check. If the image has no HTTP client, the check will use a shell TCP request to port 8080 and look for `healthy`. No extra image will be added only to supply `curl`.

### Spring configuration

Change only the two base URL lines in `src/main/resources/application.properties`, using the same placeholder style as the database settings:

```properties
docviewer.sales.base-url=${DOCVIEWER_SALES_BASE_URL:http://localhost:8081}
docviewer.service.base-url=${DOCVIEWER_SERVICE_BASE_URL:http://localhost:8082}
```

Defaults stay `8081` and `8082`. A demo points the process at Compose:

```bash
DOCVIEWER_SALES_BASE_URL=http://localhost:9091 \
DOCVIEWER_SERVICE_BASE_URL=http://localhost:9092 \
mvn spring-boot:run
```

No domain, application, adapter, or client code changes. The relative paths already match the mappings.

### Stub files

Success stubs use a path pattern and a lower WireMock priority, so any other VIN still returns documents. Failure stubs use one exact VIN and a higher priority, so they win only for that VIN. Failure is HTTP 500. The same search sends one VIN to both systems, so each mock fails on a different VIN. That is what makes partial failure observable without stopping a container.

| Demo | VIN | Sales `GET /vehicles/{vin}/documents` | Service `GET /vehicles/{vin}/repair-orders` | API result |
| --- | --- | --- | --- | --- |
| Normal | `1HGCM82633A004352` | 200, one sales document | 200, one repair order | 200 `SUCCESS` |
| Sales down | `1HGCM82633A004351` | 500 | 200 | 200 `PARTIAL_SUCCESS` |
| Service down | `1HGCM82633A004353` | 200 | 500 | 200 `PARTIAL_SUCCESS` |
| Both down | `1HGCM82633A004359` | 500 | 500 | 502, both `FAILED` |

Success JSON uses the field names in the tables above, including `createdAt` and `openedAt` as `2024-05-01T10:15:30Z`. The VINs are 17 characters and remain valid if the strict VIN pattern is restored. `Vin` is not part of this change.

### Files in Phase B

Create:

- `mock-services/sales/mappings/documents-success.json`
- `mock-services/sales/mappings/documents-failure.json`
- `mock-services/service/mappings/repair-orders-success.json`
- `mock-services/service/mappings/repair-orders-failure.json`
- `docs/mock-services-implementation-report.md` after verification

Modify:

- `compose.yaml`, by adding the two services
- `src/main/resources/application.properties`, the two base URL lines only
- `README.md`, the Sales and Service startup section, so it matches the Compose ports and the variables that will actually work

Leave unchanged: domain, application, adapters, clients, `pom.xml`, `ExternalDocumentAdapterTest`, and the PostgreSQL service.

### Phase C checks

1. `docker compose up -d` and both mock health checks.
2. `curl` each success and failure URL on 9091 and 9092.
3. Start the application with the two environment variables and call `GET /api/v1/vehicles/{vin}/documents` for the four VINs above.
4. Run `mvn test` and confirm the in-process WireMock tests still pass.
5. Confirm PostgreSQL from the same Compose file still accepts the existing defaults.
