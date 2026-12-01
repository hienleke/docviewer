# Unified Document Viewer

A dealership user needs one place to find the documents held for a vehicle. Those documents live in two systems, Sales and Service. This service accepts one VIN, asks both systems, and returns one list. Every document in that list says whether it came from Sales or Service.

The HTTP API is the interface. There is no graphical user interface in this repository. The design, concurrency model, and failure rules are in [docs/architecture.md](docs/architecture.md).

## Capabilities

- `GET /api/v1/vehicles/{vin}/documents` searches one VIN.
- Sales and Service are called together. Sales documents stay ahead of Service documents.
- One unsuccessful source still returns the other source's documents.
- Both unsuccessful sources return HTTP 502.
- An invalid VIN returns HTTP 400. Neither source is called, and no history row is written.
- Each accepted search inserts one `search_history` row. The row stores the VIN, the time, each source status, and the document count. It does not store document files.

## Technology

| Choice | What it is here |
| --- | --- |
| Java 21 | `java.version` in `pom.xml` |
| Spring Boot 3.5.16 | Parent POM. Spring MVC |
| Maven | The only build |
| PostgreSQL 16 | `postgres:16-alpine` in `compose.yaml`. Tests use the same major version through Testcontainers |
| Spring JDBC `JdbcClient` | One insert into `search_history` |
| Flyway | `src/main/resources/db/migration/V1__create_search_history.sql` runs on startup |
| `RestClient` | One client for Sales and one for Service. Connect timeout 1 second, read timeout 1.5 seconds |
| `CompletableFuture` | Both source calls share `documentSearchExecutor`: 2 threads and a queue of 8 |
| WireMock 3.13.1 | In-process stand-in during `ExternalDocumentAdapterTest`, and two Compose containers for a manual demo |
| Springdoc OpenAPI 2.8.17 | Swagger UI |
| Spring Boot Actuator | Liveness and readiness only |

## Project structure

```text
com.keyloop.operate.docviewer
├── api                         HTTP, validation entry, problem responses
├── application
│   ├── port.in                 SearchDocumentsUseCase
│   ├── port.out                Sales, Service, and history ports
│   └── service                 SearchDocumentsService
├── domain
│   ├── model                   Vin, Document, source results, history
│   └── exception               Invalid VIN, source failure, source timeout
└── infrastructure
    ├── sales / service         RestClient adapters
    ├── persistence             JDBC history insert
    └── config                  Clients, timeouts, executor
```

## Prerequisites

- JDK 21
- Apache Maven
- Docker, with the daemon running
- Docker Compose v2, invoked as `docker compose`

`mvn test` starts its own PostgreSQL container. Docker must be running first. A search through the local API also needs PostgreSQL, from Compose or another server at the configured URL, and the two mock APIs when the default base URLs are used.

## Local setup

### 1. PostgreSQL, Sales, and Service

From the repository root:

```bash
docker compose up -d
```

| Service | Image | Host port |
| --- | --- | --- |
| `postgres` | `postgres:16-alpine` | 5432 |
| `sales-mock` | `wiremock/wiremock:3.13.1` | 9091 |
| `service-mock` | `wiremock/wiremock:3.13.1` | 9092 |

PostgreSQL uses database `docviewer`, user `docviewer`, and password `docviewer`. Those values match the application defaults. They are local development credentials.

Sales answers `GET /vehicles/{vin}/documents` on port 9091. Service answers `GET /vehicles/{vin}/repair-orders` on port 9092. Mappings live in `mock-services/sales/mappings` and `mock-services/service/mappings`. A VIN that does not match a failure mapping receives HTTP 200 and one document. These VINs are the failure demo:

| VIN | Sales | Service |
| --- | --- | --- |
| `1HGCM82633A004352` | 200 | 200 |
| `1HGCM82633A004351` | 500 | 200 |
| `1HGCM82633A004353` | 200 | 500 |
| `1HGCM82633A004359` | 500 | 500 |

The failure mappings match those exact VIN prefixes, not every VIN that ends in `1`, `3`, or `9`.

Check the containers:

```bash
docker compose ps
curl -sS http://localhost:9091/__admin/health
curl -sS http://localhost:9092/__admin/health
```

Each health URL returns JSON with `"status":"healthy"`.

If a port is taken, Compose names it. `5432` is PostgreSQL, `9091` is Sales, `9092` is Service, and the application uses `8080`.

### 2. Addresses

| System | Property | Environment variable | Default |
| --- | --- | --- | --- |
| Database URL | `spring.datasource.url` | `DOCVIEWER_DB_URL` | `jdbc:postgresql://localhost:5432/docviewer` |
| Database user | `spring.datasource.username` | `DOCVIEWER_DB_USERNAME` | `docviewer` |
| Database password | `spring.datasource.password` | `DOCVIEWER_DB_PASSWORD` | `docviewer` |
| Sales | `docviewer.sales.base-url` | `DOCVIEWER_SALES_BASE_URL` | `http://localhost:9091` |
| Service | `docviewer.service.base-url` | `DOCVIEWER_SERVICE_BASE_URL` | `http://localhost:9092` |
| Connect timeout | `docviewer.external.connect-timeout` |  | `1s` |
| Read timeout | `docviewer.external.response-timeout` |  | `1500ms` |

A local Compose database needs none of the database variables. A process started before a properties change keeps the old values until restart.

A Sales body the adapter accepts:

```json
{
  "salesDocuments": [
    {
      "documentId": "s-1",
      "title": "Order",
      "documentType": "CONTRACT",
      "createdAt": "2024-05-01T10:15:30Z",
      "externalReference": "SO-1"
    }
  ]
}
```

A Service body the adapter accepts:

```json
{
  "repairOrders": [
    {
      "orderId": "r-1",
      "description": "Brake service",
      "category": "REPAIR",
      "openedAt": "2024-05-01T10:15:30Z",
      "documentKey": "RO-1"
    }
  ]
}
```

HTTP 200 with an empty array is a successful source with no documents. HTTP 404 and any other non-success status fail that source. The API response uses `id`, `name`, `type`, `createdAt`, `reference`, and `source`.

## Run the application

```bash
mvn spring-boot:run
```

Flyway applies `V1__create_search_history` when the table is absent. The process listens on port 8080. Startup is complete when the log contains `Started DocviewerApplication`.

Swagger UI: [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html), which redirects to [http://localhost:8080/swagger-ui/index.html](http://localhost:8080/swagger-ui/index.html). The OpenAPI document is [http://localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs). Opening Swagger UI does not call Sales or Service. Try it out does.

## Tests

```bash
mvn test
```

Docker must be running. Spring tests use Testcontainers and `jdbc:tc:postgresql:16-alpine:///docviewer` from `src/test/resources/application.properties`. They do not use the Compose database. They do not need the Compose mock processes. `ExternalDocumentAdapterTest` starts WireMock inside the test JVM.

## API usage

Base URL: `http://localhost:8080`.

A VIN must be exactly 17 characters from `A-Z` and `0-9`, excluding `I`, `O`, and `Q`. The service trims surrounding spaces and uppercases letters before that check. `1hgcm82633a004352` is accepted and returned as `1HGCM82633A004352`.

With Compose running, the four requests below are the demo.

### Both sources succeed

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A004352/documents"
```

HTTP 200. `aggregationStatus` is `SUCCESS`. Both source statuses are `SUCCESS`. The list contains Sales document `s-1`, then Service document `r-1`.

### Sales fails

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A004351/documents"
```

HTTP 200. `aggregationStatus` is `PARTIAL_SUCCESS`. `salesStatus` is `FAILED` and `serviceStatus` is `SUCCESS`. Only `r-1` is included.

### Service fails

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A004353/documents"
```

HTTP 200. `aggregationStatus` is `PARTIAL_SUCCESS`. `salesStatus` is `SUCCESS` and `serviceStatus` is `FAILED`. Only `s-1` is included.

### Both sources fail

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A004359/documents"
```

HTTP 502 `application/problem+json`. The title is `Document sources unavailable`. There is no `documents` array. Both statuses are `FAILED`.

### Invalid VIN

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A00435I/documents"
```

HTTP 400 `application/problem+json`. The detail is `VIN must be 17 characters from A-Z and 0-9, excluding I, O, and Q`. `O` and `Q` are rejected the same way. The search is not called, and no history row is written.

A source that exceeds its HTTP timeout is `TIMED_OUT`. One timed-out source and one successful source is still `PARTIAL_SUCCESS`. The Compose stubs do not delay. They use HTTP 500, which the API reports as `FAILED`.

An unknown path is HTTP 404. A method other than GET on this path is HTTP 405. A failure while saving history, and any other unexpected failure, is HTTP 500 with detail `The search could not be completed.` When the search executor cannot accept another task because its 2 threads and queue of 8 are full, the response is HTTP 503 with title `Search unavailable` and detail `The search could not be accepted.` That 503 is capacity exhaustion of this process. It is not HTTP 429, and no history row is written. None of these error bodies include the exception text.

A caller may send `X-Request-ID`. A value of 1 to 64 characters from `A-Z`, `a-z`, `0-9`, `_`, and `-` is kept and returned. A missing value, a space, a control character, or a longer value is replaced with a UUID. The id is not the VIN.

## Health

```bash
curl http://localhost:8080/actuator/health/liveness
curl http://localhost:8080/actuator/health/readiness
```

Liveness is up when the process is up. It does not check PostgreSQL, Sales, or Service. Readiness is up when the process can use PostgreSQL. Sales or Service being down does not change either check. Only the health endpoints are exposed.

## Security

This assessment does not authenticate callers and does not authorize a VIN. That is requirements assumption A-2. Do not send a production database password through the defaults below. Set `DOCVIEWER_DB_URL`, `DOCVIEWER_DB_USERNAME`, and `DOCVIEWER_DB_PASSWORD` for any other database. Sales and Service have no credential in this build.

The process sets `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`, `X-Frame-Options: DENY`, and `Referrer-Policy: no-referrer` on API responses, problem responses, and Swagger UI. It does not enable CORS, HSTS, or a content security policy. It does not rate-limit. A full search pool returns HTTP 503 for capacity exhaustion of that pool. Actuator exposes health only. The design notes, including what is left to a gateway, are in [docs/security-review.md](docs/security-review.md).

## AI collaboration

An AI coding assistant was used to explore the design, implement the vertical slices, and draft documentation. The assistant's suggestions were checked against this repository before they were kept.

The checks that are actually in the tree are domain and application unit tests, adapter tests, persistence tests, HTTP tests, failure-path tests, and Actuator health tests. `mvn test` is the command that runs them. Where an earlier note disagreed with the code, this README and [docs/architecture.md](docs/architecture.md) follow the code.

The running design does not include WebFlux, Redis, Kafka, a circuit breaker, automatic retry, custom metrics, Prometheus, Grafana, or distributed tracing. Those were not added to make the documents look larger than the implementation.

## Shutdown

Stop the application with Ctrl+C in the terminal that is running `mvn spring-boot:run`.

Stop PostgreSQL and both mock APIs:

```bash
docker compose down
```

`down` removes the three containers. This Compose file does not declare a database volume, so the local `search_history` rows are removed with the PostgreSQL container.
