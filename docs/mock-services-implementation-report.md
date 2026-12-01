# Mock services implementation report

Manual demo environment for the Sales and Service contracts already implemented by the adapters. No domain, application, adapter, client, test, or `pom.xml` file was changed.

## Files

Created:

- `mock-services/sales/mappings/documents-success.json`
- `mock-services/sales/mappings/documents-failure.json`
- `mock-services/service/mappings/repair-orders-success.json`
- `mock-services/service/mappings/repair-orders-failure.json`
- `docs/mock-services-implementation-report.md`

Modified:

- `compose.yaml` — added `sales-mock` and `service-mock`. The `postgres` service is unchanged.
- `src/main/resources/application.properties` — only the two base URL lines.
- `README.md` — Compose startup, environment variables, four demo requests, health checks, and port conflicts.

`docs/mock-services-audit.md` was already present from Phase A and was not edited.

## Contracts

Both mocks are WireMock 3.13.1. A success mapping has priority 5. A failure mapping has priority 1, so it wins for its VINs. WireMock treats a lower number as higher priority. Failure is HTTP 500 with no delay.

| Source | Method and path | Host |
| --- | --- | --- |
| Sales | `GET /vehicles/{vin}/documents` | `localhost:9091` |
| Service | `GET /vehicles/{vin}/repair-orders` | `localhost:9092` |

Sales 200 body:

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

Service 200 body:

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

Each failure file is one stub. Its `urlPathPattern` matches two exact VINs:

| File | VINs that return HTTP 500 |
| --- | --- |
| `documents-failure.json` | `1HGCM82633A004351`, `1HGCM82633A004359` |
| `repair-orders-failure.json` | `1HGCM82633A004353`, `1HGCM82633A004359` |

Every other VIN that matches `[A-Za-z0-9]+` receives the success body.

Application defaults remain `http://localhost:8081` and `http://localhost:8082`. A demo overrides them:

```properties
docviewer.sales.base-url=${DOCVIEWER_SALES_BASE_URL:http://localhost:8081}
docviewer.service.base-url=${DOCVIEWER_SERVICE_BASE_URL:http://localhost:8082}
```

## Containers and health checks

`docker image inspect` and `docker run --rm --entrypoint sh wiremock/wiremock:3.13.1` showed:

- `curl` is installed at `/usr/bin/curl`. `wget` is also installed.
- The image already defines `HEALTHCHECK CMD-SHELL curl -f http://localhost:8080/__admin/health || exit 1`.

Compose repeats that command so the check is visible in `compose.yaml`. Interval 5 seconds, timeout 5 seconds, 10 retries, start period 5 seconds. No extra container was added. PostgreSQL still uses `pg_isready`.

Host ports publish the container's port 8080: Sales `9091:8080`, Service `9092:8080`. Mapping directories are mounted read-only at `/home/wiremock/mappings`.

## Commands

```bash
docker compose config
docker compose up -d
docker compose ps
curl -sS http://localhost:9091/__admin/health
curl -sS http://localhost:9092/__admin/health
```

Direct mock calls used the four VINs against both paths. The application was then started with JDK 21.0.12.1:

```bash
DOCVIEWER_SALES_BASE_URL=http://localhost:9091 \
DOCVIEWER_SERVICE_BASE_URL=http://localhost:9092 \
mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8090
```

Port 8080 was already taken by another Java process (PID 57632). That process was left running. Verification used port 8090. The process on 8090 was stopped after the checks (PID 58871). Compose was left up.

History was read with:

```bash
docker exec docviewer-postgres-1 psql -U docviewer -d docviewer \
  -c "select vin, sales_status, service_status, document_count, searched_at from search_history where vin in ('1HGCM82633A004352','1HGCM82633A004351','1HGCM82633A004353','1HGCM82633A004359') order by searched_at desc;"
```

Then `mvn test` with `JAVA_HOME` set to Homebrew OpenJDK 21.

## Results

`docker compose config` succeeded. After `docker compose up -d`, `docker compose ps` showed all three services healthy within about 11 seconds:

- `postgres` — healthy
- `sales-mock` — healthy
- `service-mock` — healthy

`GET /__admin/health` on 9091 and 9092 returned HTTP 200, `"status":"healthy"`, `"version":"3.13.1"`.

Direct mock calls, all observed:

| Request | Status |
| --- | --- |
| Sales `.../1HGCM82633A004352/documents` | 200, `s-1` |
| Sales `.../1HGCM82633A004351/documents` | 500 |
| Sales `.../1HGCM82633A004353/documents` | 200, `s-1` |
| Sales `.../1HGCM82633A004359/documents` | 500 |
| Service `.../1HGCM82633A004352/repair-orders` | 200, `r-1` |
| Service `.../1HGCM82633A004351/repair-orders` | 200, `r-1` |
| Service `.../1HGCM82633A004353/repair-orders` | 500 |
| Service `.../1HGCM82633A004359/repair-orders` | 500 |

The four VINs passed the running application's `Vin` check. API results on port 8090:

| VIN | HTTP | Aggregation | Sales | Service | Documents |
| --- | --- | --- | --- | --- | --- |
| `1HGCM82633A004352` | 200 | `SUCCESS` | `SUCCESS` | `SUCCESS` | `s-1` then `r-1` |
| `1HGCM82633A004351` | 200 | `PARTIAL_SUCCESS` | `FAILED` | `SUCCESS` | `r-1` only |
| `1HGCM82633A004353` | 200 | `PARTIAL_SUCCESS` | `SUCCESS` | `FAILED` | `s-1` only |
| `1HGCM82633A004359` | 502 | not returned | `FAILED` | `FAILED` | no `documents` field |

The 502 body was `application/problem+json` with title `Document sources unavailable`.

The newest `search_history` rows, all at `2026-11-30 16:45:40Z`, match those outcomes: document counts 2, 1, 1, and 0. Older rows for `1HGCM82633A004352` were already in the database. Recreating the Postgres container did not remove them, so the existing volume was kept.

## Tests

`mvn test` on 2026-11-30 at 23:45 local time: 79 tests, 2 failures, 0 errors.

Passed, including the checks this phase had to preserve:

- `ExternalDocumentAdapterTest` — 9 tests, the in-process WireMock suite
- `SearchDocumentsPersistenceIntegrationTest` — 5 tests, Testcontainers
- `SearchHistorySchemaTest` — 2 tests
- `JdbcSearchHistoryRepositoryTest` — 4 tests

Failures, both caused by the current `Vin` pattern `^[A-Z0-9]+$`. The strict pattern is commented out in `Vin.java`. This phase did not change that file.

- `VinTest.rejectsNullBlankShortAndForbiddenCharacters` expected `InvalidVinException` for a forbidden VIN and did not get one.
- `DocumentSearchControllerTest.anInvalidVinIsRejectedBeforeTheSearch` expected HTTP 400 and received 500, because `Vin.parse` now accepts that value and the mocked search then fails.

A live call to `GET /api/v1/vehicles/1HGCM82633A00435I/documents` on port 8090 also returned HTTP 500, `Search failed`. The domain accepted `I`, and the database check `^[A-HJ-NPR-Z0-9]{17}$` still rejects it. README now records that observed response. The four demo VINs do not contain `I`, `O`, or `Q`.

## Limitations

- The documented `mvn spring-boot:run` port is 8080. This run could not bind 8080, so the four API calls were made on 8090. Swagger UI was not opened in a browser.
- The verification process on 8090 was stopped. Compose is still running.
- Failure mappings use one regular expression for two VINs rather than two separate stub objects. The curl results show each VIN hit the intended stub.
- No delay-based timeout was added. A slow mock can still be cut off by the 3 second aggregation deadline.
- `docs/external-api-contracts.md` still describes 1 second and 2 second timeouts. `application.properties` currently sets 3 seconds and 5 seconds. Those lines were not part of this change.
