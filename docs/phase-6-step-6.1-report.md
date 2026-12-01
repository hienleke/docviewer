# Phase 6.1 report

Step 6.1 adds `GET /api/v1/vehicles/{vin}/documents`. The controller calls the existing `SearchDocumentsUseCase`. `SearchDocumentsService`, the domain, the repository, and the Sales and Service adapters were not changed. Springdoc was not added.

## 1. Files

Created:

- `src/main/java/com/keyloop/operate/docviewer/api/DocumentSearchController.java`
- `src/main/java/com/keyloop/operate/docviewer/api/DocumentSearchResponse.java`
- `src/main/java/com/keyloop/operate/docviewer/api/DocumentResponse.java`
- `src/main/java/com/keyloop/operate/docviewer/api/DocumentSearchMapper.java`
- `src/main/java/com/keyloop/operate/docviewer/api/ApiExceptionHandler.java`
- `src/test/java/com/keyloop/operate/docviewer/api/DocumentSearchControllerTest.java`
- `src/test/java/com/keyloop/operate/docviewer/api/DocumentSearchMapperTest.java`
- `docs/phase-6-step-6.1-report.md`

No existing file was modified.

## 2. Endpoint and HTTP contract

```http
GET /api/v1/vehicles/{vin}/documents
```

There is no request body and no query parameter. Spring injects `SearchDocumentsUseCase`. The running bean is still `SearchDocumentsService`.

Every call that passes VIN validation runs a new search. The existing service writes one history row after both external calls, including when `aggregationStatus` is `FAILED`. Repeating the GET adds another row. An invalid VIN is rejected before `search`, so nothing is stored and neither external system is called.

| Result | HTTP |
| --- | --- |
| `SUCCESS`, including two empty lists | 200 and `DocumentSearchResponse` |
| `PARTIAL_SUCCESS` | 200 and `DocumentSearchResponse` |
| `FAILED`, including both timeouts | 502 problem response, no `documents` array |
| `InvalidVinException` | 400 |
| `DataAccessException` or `IllegalStateException` | 500 |

The controller does not recompute aggregation. It reads `aggregationStatus()` and returns 502 only when that value is `FAILED`.

## 3. Request validation

The path value is passed to `Vin.parse`. There is no second pattern and no Bean Validation dependency. The canonical uppercase VIN is what the use case receives and what the 200 body returns.

## 4. Response DTO design

`DocumentSearchResponse` carries `vin`, `aggregationStatus`, `salesStatus`, `serviceStatus`, and `documents`. `DocumentResponse` carries `id`, `name`, `type`, `createdAt`, `reference`, and `source`. Status and source fields use the domain enums. `createdAt` is a domain `Instant`, written as ISO-8601 by Jackson. `searchedAt` is not included.

`DocumentSearchMapper` copies `result.documents()`, which is already Sales then Service. It does not drop documents and does not turn an empty success into a failure. The response types do not reference the Sales or Service payload records.

## 5. Exception mapping

`ApiExceptionHandler` returns `ProblemDetail` with `application/problem+json`.

| Case | Title | Detail |
| --- | --- | --- |
| Invalid VIN | `Invalid VIN` | `InvalidVinException.getMessage()` |
| Total failure | `Document sources unavailable` | `Sales and Service did not return documents.` plus `salesStatus` and `serviceStatus` from the result |
| Persistence or unexpected application failure | `Search failed` | `The search could not be completed.` |

The 500 handler does not read the exception message. It logs the exception on the server. It does not retry either external call. The handler is limited to `InvalidVinException`, `DataAccessException`, and `IllegalStateException`. `DataAccessException` is the exception `JdbcSearchHistoryRepository` already lets out of `save`. The handler does not catch `Exception`.

Total failure is not an exception. The controller asks the handler to build that 502 response after `search` returns.

## 6. Tests and result

Controller tests use `@WebMvcTest` and a Mockito `SearchDocumentsUseCase`. They do not start PostgreSQL. Mapper tests are plain JUnit.

Command, with `JAVA_HOME` set to Homebrew OpenJDK 21.0.12.1:

```text
mvn test
```

Result at 2026-11-30T18:56:06+07:00:

```text
Tests run: 73, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

`DocumentSearchControllerTest`: 9 tests, 0 failures. `DocumentSearchMapperTest`: 3 tests, 0 failures. `SearchDocumentsServiceTest`: 13 tests, 0 failures. `SearchDocumentsPersistenceIntegrationTest`: 5 tests, 0 failures. Flyway still applied version 1 on PostgreSQL 16.15 through Testcontainers 1.21.4.

The application was not called by hand. PostgreSQL is accepting connections on port 5432. Nothing is listening on the configured Sales port 8081 or Service port 8082, so a valid VIN search cannot be completed against the running process.

## 7. Architecture

The API package depends on `SearchDocumentsUseCase` and the domain model. It does not call the Sales or Service adapters, JDBC, or `SearchDocumentsService` by type. The mapper has no Spring or database import. Domain and application sources were not edited.

## 8. Assumptions

The 502 body includes `salesStatus` and `serviceStatus` because the approved contract asks for them. A client can tell `FAILED` from `TIMED_OUT`. Both still use HTTP 502.

OpenAPI remains a later step. There is still no documented curl example in a README.
