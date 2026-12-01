# Phase 6.0 – REST API Readiness Audit

Read-only inspection before adding an HTTP API. No production code, test, `pom.xml`, or configuration was changed. Maven was not run.

The assessment requires a REST API a reviewer can call with one VIN. It does not name the path or the status codes. `docs/requirements.md` FR-6 and AC-5 are the assessment requirements. Partial failure, the VIN rule, and the error shape are assumptions A-1, A-3, and A-15. `docs/implementation-plan.md` still lists R2DBC, WebFlux, and a document snapshot. Those checkboxes are not the implementation. The running design is Spring MVC, `JdbcClient`, and search history only.

## 1. Existing API implementation status

There is no HTTP endpoint.

`src/main/java/com/keyloop/operate/docviewer/api` contains only `package-info.java`. A search of `src/main` finds no `@RestController`, `@ControllerAdvice`, or `@GetMapping`. `spring-boot-starter-web` is on the classpath, so Tomcat and Jackson are already present. `application.properties` does not set `server.port`. A local process would listen on port 8080 and would expose no search route.

The callable behavior exists behind `SearchDocumentsUseCase`:

- `SearchDocumentsService` is a Spring bean created by `SearchDocumentsConfiguration`.
- `search(Vin)` calls Sales and Service, builds a `DocumentSearchResult`, then saves `SearchHistory`.
- The controller can depend on `SearchDocumentsUseCase`. The bean is `SearchDocumentsService`, which implements that port. No new application service is required.

`SourceFailureException` and `SourceTimeoutException` do not leave `search`. `SearchDocumentsService.call` turns them into a `SourceResult`. A total failure is a returned `DocumentSearchResult` whose `aggregationStatus()` is `FAILED`, not an exception. History is saved before that return, including when both sources failed.

These exceptions can leave `search`:

| Exception | When |
| --- | --- |
| `IllegalStateException` | The wait is interrupted, or a future fails with something other than the runtime exceptions `call` already handles. |
| `DataAccessException` | `JdbcSearchHistoryRepository.save` fails. The service does not catch it. |
| Any other runtime exception from `save` | Same path. The unit test uses `IllegalStateException` for this case. |

`InvalidVinException` is thrown by `Vin`, not by `search`. The use-case javadoc says the VIN is already validated.

## 2. Proposed endpoint and HTTP method

```http
GET /api/v1/vehicles/{vin}/documents
```

This matches FR-1 and the path already written in the Phase 6 checklist. The resource is the documents for one vehicle. `GET` is the method a reviewer expects for that read.

Each accepted call inserts one `search_history` row. `GET` is therefore not a safe method: repeating it adds another history row and calls both external systems again. That follows DR-5 and A-11. It is not a reason to change the path. The documented request should say that a call records a search.

No request body. No query parameters. No authentication, per A-2.

## 3. Request and response contracts

The controller calls `Vin.parse` on the path value, then `SearchDocumentsUseCase.search`. The JSON is mapped from `DocumentSearchResult` and `Document`. It must not use `SalesDocumentsResponse`, `ServiceRepairOrdersResponse`, or their field names (`salesDocuments`, `repairOrders`, `documentId`, `title`, `orderId`, `documentKey`, and the other external names).

Successful and partial responses use `200` and this body. Enum values are the Java names.

```json
{
  "vin": "1HGCM82633A004352",
  "aggregationStatus": "PARTIAL_SUCCESS",
  "salesStatus": "SUCCESS",
  "serviceStatus": "FAILED",
  "documents": [
    {
      "id": "sales-1",
      "name": "Order form",
      "type": "PDF",
      "createdAt": "2024-01-01T00:00:00Z",
      "reference": "sales-1-ref",
      "source": "SALES"
    }
  ]
}
```

| JSON field | Source |
| --- | --- |
| `vin` | `Vin.value()` after parse, so the client sees the canonical uppercase VIN |
| `aggregationStatus` | `DocumentSearchResult.aggregationStatus()` |
| `salesStatus` | `result.sales().status()` |
| `serviceStatus` | `result.service().status()` |
| `documents` | `result.documents()`, already Sales then Service |

`searchedAt` is on `DocumentSearchResult` and is the instant stored in history. It is not required by the assessment. Leave it out of the first response unless the review asks for it.

Document fields are the domain fields from A-4. `createdAt` is an ISO-8601 instant. Spring Boot's Jackson already writes `Instant` as a string.

Status combinations the mapper must preserve:

| Sales | Service | HTTP | `aggregationStatus` | Documents |
| --- | --- | --- | --- | --- |
| `SUCCESS` | `SUCCESS` | 200 | `SUCCESS` | Both lists, Sales first. Empty lists stay `SUCCESS`. |
| `SUCCESS` | `FAILED` or `TIMED_OUT` | 200 | `PARTIAL_SUCCESS` | Sales documents only |
| `FAILED` or `TIMED_OUT` | `SUCCESS` | 200 | `PARTIAL_SUCCESS` | Service documents only |
| Neither is `SUCCESS` | Neither is `SUCCESS` | 502 | Not a success body | No document list. See section 5. |

The mapper copies the result. It does not sort again, drop a source, or turn an empty success into a failure.

## 4. Validation strategy

VIN validation already exists. `Vin.parse` trims, uppercases with `Locale.ROOT`, and rejects anything that is not `^[A-HJ-NPR-Z0-9]{17}$`. The compact constructor applies the same pattern. `InvalidVinException` carries one fixed message and does not include the rejected text:

```text
VIN must be 17 characters from A-Z and 0-9, excluding I, O, and Q
```

`VinTest` already covers null, blank, the wrong length, and `I`, `O`, and `Q`.

The API should call `Vin.parse` and nothing else. Do not add `spring-boot-starter-validation`, a `@Pattern` on the controller, or a second regular expression. A second pattern would drift from A-3.

`InvalidVinException` is the only validation error that becomes HTTP 400. It is thrown before `search`, so AC-10 holds: no external call and no history row. A missing path segment does not match this route and stays Spring's 404. That is not a VIN error.

The handler may use `InvalidVinException.getMessage()` as the problem detail. That message is the public rule. It must not do the same for `DataAccessException` or `IllegalStateException`. Those messages can contain SQL or internal causes.

## 5. Error-to-HTTP mapping

Errors use Spring's `ProblemDetail`, which is already on the classpath through `spring-boot-starter-web`. Content type is `application/problem+json`. The body follows A-15: `title`, `status`, and `detail`. No exception class name, no stack trace, and no message copied from an internal failure.

```json
{
  "title": "Invalid VIN",
  "status": 400,
  "detail": "VIN must be 17 characters from A-Z and 0-9, excluding I, O, and Q"
}
```

| Outcome | HTTP | Body |
| --- | --- | --- |
| `InvalidVinException` | 400 | Title `Invalid VIN`. Detail is the fixed exception message. |
| `aggregationStatus` `SUCCESS` or `PARTIAL_SUCCESS` | 200 | The success document from section 3. One failed or timed-out source does not change the status code. |
| `aggregationStatus` `FAILED` | 502 | Title `Document sources unavailable`. Detail `Sales and Service did not return documents.` `salesStatus` and `serviceStatus` are included so the client can tell `FAILED` from `TIMED_OUT`. `documents` is omitted. |
| `DataAccessException`, `IllegalStateException`, or any other unexpected exception | 500 | Title `Search failed`. Detail `The search could not be completed.` The exception message is not copied. |

502 is one code for every total failure, including both timeouts. `SourceStatus` already distinguishes timeout from failure. A separate 504 would add a second rule the domain does not have.

A total failure must not be HTTP 200 with an empty `documents` array. `search` returns that result after saving history. The controller has to read `aggregationStatus()` and choose 502. An empty successful list is different: both statuses are `SUCCESS`, the HTTP status stays 200, and `documents` is `[]`.

`SourceFailureException` and `SourceTimeoutException` are not mapped to their own status codes. On the current service they never reach the controller. If one did escape, it would fall through to 500, because the service had failed to contain it.

History failure stays 500. The external calls have already finished. The handler does not retry them and does not return the documents as a success.

## 6. OpenAPI dependency status

Springdoc is not installed. `pom.xml` has no `springdoc` artifact, and there is no OpenAPI configuration.

The minimum addition, when implementation is approved, is:

```xml
org.springdoc:springdoc-openapi-starter-webmvc-ui
```

Spring Boot 3.5.16 does not manage that artifact. The implementation step has to pin a 2.8 release and confirm it supports Boot 3.5 before adding it. The starter publishes `/v3/api-docs` and Swagger UI without a custom `OpenAPI` bean. Do not add the dependency in this audit.

The WebMvc starter is the one that matches this application. The WebFlux starter does not.

## 7. Required source files

Create these when implementation starts. Do not change the domain, the application service, the repository, or the Sales and Service adapters.

| File | Role |
| --- | --- |
| `api/DocumentSearchController.java` | `GET /api/v1/vehicles/{vin}/documents`. Depends on `SearchDocumentsUseCase`. Parses the VIN, maps a non-failed result to 200, and maps `FAILED` to 502. |
| `api/DocumentSearchResponse.java` | Response record: VIN, aggregation status, both source statuses, documents. |
| `api/DocumentResponse.java` | One document: id, name, type, createdAt, reference, source. |
| `api/DocumentSearchMapper.java` | Copies a `DocumentSearchResult` into those records. No business rules. |
| `api/ApiExceptionHandler.java` | Maps `InvalidVinException` to 400 and unexpected exceptions to 500 using `ProblemDetail`. |
| `api/DocumentSearchControllerTest.java` | MockMvc coverage listed in section 8. |
| `api/DocumentSearchMapperTest.java` | Mapping coverage, without Spring. |

`pom.xml` changes only if OpenAPI is approved. `application.properties` does not need a new key for the endpoint.

## 8. Test strategy

`spring-boot-starter-test` already includes MockMvc. No current test uses it. Controller tests should be `@WebMvcTest` with a Mockito `SearchDocumentsUseCase`, so they do not start PostgreSQL. Mapper tests are plain JUnit.

| Test | Expectation |
| --- | --- |
| Successful request | 200, canonical VIN, `SUCCESS`, both source statuses, Sales documents before Service documents, each document's `source`. |
| Empty success | 200, `SUCCESS`, `documents` empty. |
| Invalid VIN | 400 problem body, and the use case is never called. Cover a short value and a value containing `I`. |
| Lowercase VIN | 200 and the uppercase VIN. Proves the handler used `Vin.parse`. |
| Partial failure | 200, `PARTIAL_SUCCESS`, only the successful documents, the failed or timed-out status kept. |
| Both sources fail | 502 problem body, no document array, both statuses present. Not 200. |
| Unexpected exception | Use case throws `IllegalStateException` with an internal message. 500 problem body does not contain that message. |
| History failure | Use case throws `DataAccessException`. 500, same fixed detail, message not copied. |
| Mapper | Field copy, source order, and a partial result. Assert the JSON has no `salesDocuments` or `repairOrders` property. |

A later end-to-end test can use the real service, WireMock, and Testcontainers. That is Phase 7. It is not required to prove the HTTP mapping.

## 9. Risks and unresolved decisions

1. A controller that always returns 200 would hide a total failure and break AC-13. The status split in section 5 is the proposed rule. It needs approval before coding.
2. 502 covers both `FAILED` and `TIMED_OUT`. Approve that, or ask for 504 when both sources timed out.
3. The 502 body includes the two source statuses. A-15 names title, status, and detail. The extra fields are there so the client can still see each outcome. They can be removed if the error body must stay to those three fields.
4. `searchedAt` is available and is not in the proposed JSON.
5. Each `GET` writes history and calls both systems again. The documented curl example has to say so.
6. `docs/implementation-plan.md` also lists a correlation id. A-14 asks for a request id in logs. That is not part of this contract and should not be folded into the controller step.
7. AC-5 and AC-9 still need a README request a reviewer can run. That belongs with the API implementation or Phase 8, not with this audit.
8. `docs/architecture.md` is still headings only. AC-8 remains unmet.
9. The last recorded suite is the Phase 5.3 run: 61 tests, 0 failures, 0 errors, 0 skipped. This audit did not execute it again.

## Verdict

The use case, the domain result, and VIN validation are enough for the endpoint. The missing pieces are a controller, two response records, a mapper, an exception handler, and MockMvc tests. No domain or persistence change is required.

Do not start the controller until the 200-versus-502 split in section 5 is approved.
