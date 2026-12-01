# Unified Document Viewer

A dealership user needs one place to find the documents held for a vehicle. Those documents live in two systems, Sales and Service. This service accepts one VIN, asks both systems, and returns one list. Every document in that list says whether it came from Sales or Service.

The HTTP API is the interface. There is no graphical user interface in this repository.

## Architecture

The code is a modular monolith. Each layer depends inward.

| Layer | Package | Responsibility |
| --- | --- | --- |
| API | `com.keyloop.operate.docviewer.api` | `GET /api/v1/vehicles/{vin}/documents`, response records, and HTTP error mapping |
| Application | `application.port.in`, `application.port.out`, `application.service` | `SearchDocumentsUseCase` and `SearchDocumentsService`, which call the two source ports together and then save history |
| Domain | `domain.model`, `domain.exception` | `Vin`, `Document`, source and aggregation statuses, and the search result. No Spring or database types |
| Infrastructure | `infrastructure.config`, `infrastructure.sales`, `infrastructure.service`, `infrastructure.persistence` | RestClient adapters, the JDBC history repository, Flyway’s table, and the Spring beans that construct the service |

`SearchDocumentsService` submits the Sales and Service calls together on a bounded executor and waits up to 3 seconds. Sales documents stay ahead of Service documents. One failed or timed-out source does not discard the other source’s documents. If neither source succeeds, the result is a failure and the document list is empty. After both calls finish, the service inserts one `search_history` row. The database transaction is that insert. It does not stay open during the HTTP calls.

The history row stores the VIN, the time, each source’s status, and the document count. It does not store document files or the external JSON.

## Technology

| Choice | What it is here |
| --- | --- |
| Java 21 | `java.version` in `pom.xml` |
| Spring Boot 3.5.16 | Parent POM. Spring MVC, not WebFlux |
| Maven | The only build. There is no Gradle build in use |
| PostgreSQL 16 | `postgres:16-alpine` in `compose.yaml`. Tests use the same major version through Testcontainers |
| Spring JDBC `JdbcClient` | One insert into `search_history`. There is no entity relationship to map, so the adapter copies `SearchHistory` into SQL directly |
| Flyway | `src/main/resources/db/migration/V1__create_search_history.sql` runs on startup |
| `RestClient` | One client for Sales and one for Service, each with its own base URL. Connect timeout is 1 second and read timeout is 1.5 seconds, inside the 3 second aggregation deadline |
| `CompletableFuture` | The two source calls overlap on `documentSearchExecutor`: 2 threads and a queue of 8 |
| Testcontainers | The `mvn test` database. The JDBC URL in `src/test/resources/application.properties` starts PostgreSQL |
| WireMock 3.13.1 | Test-only stand-in for the Sales and Service HTTP contracts |

JDBC fits this persistence scope because the application stores one history row and never reloads it through a repository query. An object-relational mapper would add a second model beside `SearchHistory` without a second use.

## Prerequisites

- JDK 21
- Apache Maven
- Docker, with the daemon running
- Docker Compose v2, used as `docker compose`

The automated suite starts PostgreSQL itself. Docker must be running before `mvn test`. A local search through the API also needs PostgreSQL, from Compose or another server at the configured URL.

`compose.yaml` also starts two WireMock 3.13.1 containers for a manual demo. The in-process WireMock tests do not use those containers. `docs/external-api-contracts.md` records the same paths and JSON fields. It is not an official vendor specification.

## Local startup

### 1. PostgreSQL, Sales, and Service

From the repository root:

```bash
docker compose up -d
```

Compose starts:

| Service | Image | Host port |
| --- | --- | --- |
| `postgres` | `postgres:16-alpine` | 5432 |
| `sales-mock` | `wiremock/wiremock:3.13.1` | 9091 |
| `service-mock` | `wiremock/wiremock:3.13.1` | 9092 |

PostgreSQL uses database `docviewer`, user `docviewer`, and password `docviewer`. That matches the application defaults.

Sales answers `GET /vehicles/{vin}/documents` on port 9091. Service answers `GET /vehicles/{vin}/repair-orders` on port 9092. Any other VIN returns one document. These VINs return HTTP 500 from one or both mocks:

| VIN | Sales | Service |
| --- | --- | --- |
| `1HGCM82633A004352` | 200 | 200 |
| `1HGCM82633A004351` | 500 | 200 |
| `1HGCM82633A004353` | 200 | 500 |
| `1HGCM82633A004359` | 500 | 500 |

Check that the containers are healthy:

```bash
docker compose ps
curl -sS http://localhost:9091/__admin/health
curl -sS http://localhost:9092/__admin/health
```

Each health URL returns JSON with `"status":"healthy"`. `docker compose ps` shows `healthy` after the image's `curl` check against `/__admin/health` succeeds. WireMock 3.13.1 includes `curl`.

If a port is already taken, Compose names it in the error. `5432` is PostgreSQL, `9091` is Sales, `9092` is Service, and the application uses `8080`. Stop the process listening on that port, or change only the conflicting host mapping, then run `docker compose up -d` again.

### 2. Sales and Service addresses

| System | Property | Default | Path |
| --- | --- | --- | --- |
| Sales | `docviewer.sales.base-url` | `http://localhost:9091` | `GET /vehicles/{vin}/documents` |
| Service | `docviewer.service.base-url` | `http://localhost:9092` | `GET /vehicles/{vin}/repair-orders` |

`DOCVIEWER_SALES_BASE_URL` and `DOCVIEWER_SERVICE_BASE_URL` override those defaults. Each HTTP call may use 1 second to connect and 1.5 seconds to read. The search waits at most 3 seconds for both calls. Finishing that wait does not cancel a request that is still running.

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

HTTP 200 with an empty array is a successful source with no documents. HTTP 404 and any other non-success status fail that source. The field names above are the external payloads. The API response uses `id`, `name`, `type`, `createdAt`, `reference`, and `source`.

### 3. Environment

These variables override the database connection. The defaults match Compose, so a local Compose database needs none of them:

```bash
export DOCVIEWER_DB_URL=jdbc:postgresql://localhost:5432/docviewer
export DOCVIEWER_DB_USERNAME=docviewer
export DOCVIEWER_DB_PASSWORD=docviewer
```

### 4. Start the application

Use JDK 21. These variables send Sales and Service calls to the Compose mocks:

```bash
DOCVIEWER_SALES_BASE_URL=http://localhost:9091 \
DOCVIEWER_SERVICE_BASE_URL=http://localhost:9092 \
mvn spring-boot:run
```

Flyway applies `V1__create_search_history` if the table is not already there. The process listens on port 8080. Startup is up when the log contains `Started DocviewerApplication`.

Swagger UI: [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html). It redirects to [http://localhost:8080/swagger-ui/index.html](http://localhost:8080/swagger-ui/index.html). The OpenAPI document is [http://localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs). Opening Swagger UI does not call Sales or Service. Try it out on the search path does.

Application health, on the same port:

```bash
curl http://localhost:8080/actuator/health/liveness
curl http://localhost:8080/actuator/health/readiness
```

Liveness is up when the process is up. It does not check PostgreSQL, Sales, or Service. Readiness is up when the process can use PostgreSQL. Sales or Service being down does not change either check. Only the health endpoints are exposed.

A caller may send `X-Request-ID`. A value of 1 to 64 characters from `A-Z`, `a-z`, `0-9`, `_`, and `-` is kept and returned on the response. A missing value, a space, a control character, or a longer value is replaced with a UUID. The id is not the VIN.

## API usage

Base URL: `http://localhost:8080`.

Each VIN that passes validation runs a new search, calls Sales and Service, and inserts one history row. An invalid VIN does not.

The sample VIN `1HGCM82633A004352` matches the validation rule. With Compose running and the two base URL variables set, the four requests below are the demo.

A lowercase VIN such as `1hgcm82633a004352` is accepted. The response `vin` is the uppercase form. Sales documents come first. `source` is `SALES` or `SERVICE`.

### Both sources succeed

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A004352/documents"
```

HTTP 200. `aggregationStatus` is `SUCCESS`. Both source statuses are `SUCCESS`. The list contains the Sales document `s-1` and the Service document `r-1`.

### Sales fails

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A004351/documents"
```

HTTP 200. `aggregationStatus` is `PARTIAL_SUCCESS`. `salesStatus` is `FAILED` and `serviceStatus` is `SUCCESS`. Only the Service document is included.

### Service fails

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A004353/documents"
```

HTTP 200. `aggregationStatus` is `PARTIAL_SUCCESS`. `salesStatus` is `SUCCESS` and `serviceStatus` is `FAILED`. Only the Sales document is included.

### Both sources fail

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A004359/documents"
```

HTTP 502. There is no `documents` array. Both `salesStatus` and `serviceStatus` are `FAILED`.

### Invalid VIN

A VIN must be exactly 17 characters from `A-Z` and `0-9`, excluding `I`, `O`, and `Q`. Letters are uppercased and surrounding spaces are removed before that check. `1HGCM82633A00435I` contains `I`.

```bash
curl -sS -D - "http://localhost:8080/api/v1/vehicles/1HGCM82633A00435I/documents"
```

The status is 400 and the content type is `application/problem+json`. The detail is `VIN must be 17 characters from A-Z and 0-9, excluding I, O, and Q`. The search is not called, and no history row is written. `O` and `Q` are rejected the same way.

A timeout on one source is also `PARTIAL_SUCCESS`, with that source `TIMED_OUT`. The Compose stubs do not delay. They use HTTP 500, which the API reports as `FAILED`.

An unknown path is HTTP 404. A method other than GET on this path is HTTP 405. A failure while saving history, and any other unexpected failure, is HTTP 500 with detail `The search could not be completed.` The response does not include the exception text.

## Swagger UI

With the application running:

- Swagger UI: [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html), which redirects to [http://localhost:8080/swagger-ui/index.html](http://localhost:8080/swagger-ui/index.html)
- OpenAPI document: [http://localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs)

Open Swagger UI, choose `GET /api/v1/vehicles/{vin}/documents`, and use Try it out. The VIN parameter is required. Executing the request from the page calls the running application, including Sales, Service, and the history insert, for any VIN that passes validation.

## Tests

```bash
mvn test
```

Docker must be running. The Spring tests use Testcontainers and the URL `jdbc:tc:postgresql:16-alpine:///docviewer`. They do not use the Compose database, and they do not need a Sales or Service process. WireMock stands in for those HTTP calls inside `ExternalDocumentAdapterTest`.

## Shutdown

Stop the application with Ctrl+C in the terminal that is running `mvn spring-boot:run`.

Stop PostgreSQL and both mock APIs:

```bash
docker compose down
```
