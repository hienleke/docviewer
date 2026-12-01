# Phase 3.0 – External API Integration Readiness Audit

Read-only inspection before Sales and Service adapters. No production source was changed. Maven was not run in this step. Test counts below come from the existing Surefire reports in `target/surefire-reports`.

This audit answers the Step 3.0 request. It does not implement Step 3.1.

## 1. Current project structure

Maven module `com.keyloop.operate:docviewer:0.0.1-SNAPSHOT`. Parent is Spring Boot `3.5.16`. `java.version` is 21.

`pom.xml` depends on `spring-boot-starter-web` and `spring-boot-starter-test` only. WebFlux, WebClient, PostgreSQL, JPA, JDBC, Actuator, WireMock, and Testcontainers are absent.

`src/main/resources/application.properties` contains `spring.application.name=docviewer`. There is no base URL, timeout, or profile. `compose.yaml` is `services: { }`.

```
src/main/java/com/keyloop/operate/docviewer/
  DocviewerApplication.java
  api/package-info.java
  application/port/in/SearchDocumentsUseCase.java
  application/port/out/SalesDocumentPort.java
  application/port/out/ServiceDocumentPort.java
  application/port/out/SearchHistoryRepository.java
  application/service/SearchDocumentsService.java
  domain/model/          Vin, Document, DocumentSource, SourceStatus,
                         SourceResult, AggregationStatus, DocumentSearchResult,
                         SearchHistory
  domain/exception/      InvalidVinException, SourceFailureException,
                         SourceTimeoutException
```

There is no `infrastructure` package, no external DTO, no HTTP client bean, and no WireMock test.

`docs/architecture.md` is headings only. `docs/requirements.md` and `docs/application-layer.md` exist. `docs/implementation-plan.md` leaves every checkbox open, including "Configure Spring WebFlux" and "Configure Sales WebClient". Those lines are not evidence of an implementation.

Surefire reports already on disk, not re-run for this audit:

| Suite | Tests | Failures | Errors |
| --- | ---: | ---: | ---: |
| `VinTest` | 4 | 0 | 0 |
| `DocumentTest` | 3 | 0 | 0 |
| `SourceResultTest` | 4 | 0 | 0 |
| `DocumentSearchResultTest` | 4 | 0 | 0 |
| `SearchHistoryTest` | 2 | 0 | 0 |
| `SearchDocumentsServiceTest` | 13 | 0 | 0 |
| `DocviewerApplicationTests` | 1 | 0 | 0 |

### Evidence for earlier phases

The plan file's Phase 1 is not complete. Present: Maven, Java 21, Spring Boot, and a context test. Absent: PostgreSQL, a Compose database service, profiles, and a health check.

The plan file's Phase 2 is present. The VIN type is `Vin`. There is no `VehicleVin`. Domain tests exist for `Vin`, `Document`, `SourceResult`, `DocumentSearchResult`, and `SearchHistory`.

`SearchDocumentsService` already performs document aggregation. The plan file calls that Phase 4. `docs/application-layer.md` calls it Phase 3. This Step 3.0 treats external API integration as the phase being audited, and treats the existing service as code that must stay unchanged.

## 2. Existing relevant classes and responsibilities

| Type | Responsibility |
| --- | --- |
| `Vin` | 17-character VIN. `parse` trims and uppercases. Pattern `^[A-HJ-NPR-Z0-9]{17}$`. Invalid input throws `InvalidVinException` with a fixed message. |
| `Document` | `id`, `name`, `type`, `createdAt`, `reference`, `source`. Blank required strings are rejected. `withSource` returns a new instance. |
| `DocumentSource` | `SALES`, `SERVICE`. The service assigns the value. An external payload cannot choose it. |
| `SourceStatus` | `SUCCESS`, `FAILED`, `TIMED_OUT`. `SUCCESS` includes an empty document list. |
| `SourceResult` | One source outcome. A non-success result cannot contain documents. Each document source must match the result source. |
| `AggregationStatus` | `SUCCESS`, `PARTIAL_SUCCESS`, `FAILED`, derived on `DocumentSearchResult`. |
| `DocumentSearchResult` | VIN, sales result, service result, `searchedAt`. Combined documents are sales then service. |
| `SearchHistory` | VIN, time, both statuses, document count. Not a persistence mapping. |
| `SourceFailureException` | Error response or unreadable body. |
| `SourceTimeoutException` | Deadline missed. Message and cause are both required. |
| `SalesDocumentPort` | `List<Document> findByVin(Vin vin)`. Empty list means success with no documents. |
| `ServiceDocumentPort` | Same contract as the sales port. |
| `SearchHistoryRepository` | `void save(SearchHistory)`. No implementation. |
| `SearchDocumentsUseCase` | `DocumentSearchResult search(Vin vin)`. |
| `SearchDocumentsService` | Calls both ports on an injected `Executor` through `CompletableFuture`, waits up to `AGGREGATION_DEADLINE` (3 seconds), stamps source with `withSource`, then saves history. Not a Spring bean. |
| `api` | Package description only. No controller. |

An adapter implements a port by returning `List<Document>` or throwing `SourceTimeoutException` or `SourceFailureException`. It does not return `SourceResult`. The service already maps those exceptions, a null list, and any other runtime exception.

## 3. Architecture readiness assessment

| Boundary | Evidence | Result |
| --- | --- | --- |
| Domain does not depend on Spring or infrastructure | Domain imports are `java.*` and `domain.exception`. | Holds |
| Application depends on domain and declared ports | Service and ports import domain types. No infrastructure type exists. | Holds |
| Infrastructure implements output ports | No infrastructure type exists. | Not started |
| External DTOs do not leak into domain | No external DTO exists. | Holds today |
| Application does not depend on a concrete adapter | Constructor takes the three ports. | Holds |
| No `block()` or manual `subscribe()` | `src` contains no `Mono`, `Flux`, `WebClient`, `block()`, or `subscribe()`. | Holds |

The ports are synchronous. `findByVin` returns `List<Document>`. Parallelism already lives in `SearchDocumentsService` as `CompletableFuture`, not as a reactive pipeline.

The Step 3 prompt requires non-blocking WebClient and forbids `block()` and manual `subscribe()` in production reactive processing. A WebClient call returns `Mono`. The only ways to satisfy the current port are:

- `block()` inside the adapter, which that rule forbids, or
- change `SalesDocumentPort`, `ServiceDocumentPort`, and `SearchDocumentsService` to reactive types, which rewrites aggregation that this phase is forbidden to implement.

`.cursor/rules/engineering.mdc` specifies Spring MVC, RestClient, and `CompletableFuture`, and forbids reactive programming without a demonstrated requirement. `docs/requirements.md` constrains the API to synchronous HTTP. `docs/application-layer.md` records the decision to stay off WebFlux. `spring-boot-starter-web` already includes `RestClient`. WebClient is not on the classpath.

`docs/implementation-plan.md` and the Step 3 prompt still name WebFlux and WebClient. Those instructions disagree with the code and the engineering rule. Step 3.1 needs one approved client. The boundary already in the repository is a `RestClient` behind each synchronous port.

`SearchDocumentsService` is not a Spring bean. Annotating it `@Service` before a `SearchHistoryRepository` bean exists fails context startup. Phase 3 can register adapter beans and leave the service unwired.

## 4. Existing external API contract information

Confirmed by the assessment record in `docs/requirements.md`:

- The backend calls a mocked Sales System API and a mocked Service System API.
- It does not call a production dealership system.
- Both calls run for every accepted VIN, concurrently.
- Each unified document identifies Sales or Service.
- IR-5: the published brief has no path, payload, or error format.

Confirmed by code and by assumptions already written in `docs/requirements.md`:

- The lookup key is one validated `Vin`.
- The adapter must be able to build `Document` with `id`, `name`, `type`, `createdAt`, and `reference`.
- `source` is assigned by this service (A-5 and `SearchDocumentsService`).
- An empty successful list is success (A-9 and the port javadoc).
- Timeout and failure stay distinct.
- There is no retry (A-7).
- Assumption A-13 sets a 1-second connect budget and a 2-second response budget. `SearchDocumentsService.AGGREGATION_DEADLINE` is 3 seconds because the calls overlap.
- Assumption A-2 says there is no authentication. The pom has no security dependency.
- Assumption A-12 bounds a source at 100 documents. The code does not enforce that cap.

Not found in the repository:

- Sales or Service path, method, parameters, or response JSON
- Authentication header or credential
- Error JSON schema
- Whether "no documents" is HTTP 200 with an empty array, HTTP 404, or another body
- Date-time format
- A sample fixture

No client configuration exists from which a contract could be inferred.

## 5. Missing information and assumptions

These proposals need approval. They are not assessment requirements and they are not in the code.

**P-1. HTTP client.** One `RestClient` per source, using the JDK `HttpClient`. WebFlux and WebClient stay out. This is the change that conflicts with the Step 3 prompt and matches the existing ports.

**P-2. Sales mock.** `GET {sales.base-url}/vehicles/{vin}/documents`

```json
{ "salesDocuments": [
  { "documentId": "s-1", "title": "Order", "documentType": "CONTRACT",
    "createdAt": "2024-05-01T10:15:30Z", "externalReference": "SO-1" }
] }
```

**P-3. Service mock.** `GET {service.base-url}/vehicles/{vin}/repair-orders`

```json
{ "repairOrders": [
  { "orderId": "r-1", "description": "Brake service", "category": "REPAIR",
    "openedAt": "2024-05-01T10:15:30Z", "documentKey": "RO-1" }
] }
```

| `Document` | Sales JSON | Service JSON |
| --- | --- | --- |
| `id` | `documentId` | `orderId` |
| `name` | `title` | `description` |
| `type` | `documentType` | `category` |
| `createdAt` | `createdAt` | `openedAt` |
| `reference` | `externalReference` | `documentKey` |
| `source` | adapter sets `SALES` | adapter sets `SERVICE` |

Timestamps are ISO-8601 instants. A source-like field in the payload is ignored.

**P-4. Empty success.** HTTP 200 with an empty array is an empty list. HTTP 404 is `SourceFailureException`. A-6 does not name the status that means "no documents", so this choice has to be approved or replaced.

**P-5. Failure mapping.** Any other HTTP 4xx, HTTP 5xx, a connection failure, a null list, more than 100 items, and a body that cannot be mapped throw `SourceFailureException`. Connect timeout and response timeout throw `SourceTimeoutException`. The adapter does not turn those cases into an empty list. The service already does the status mapping. No retry.

**P-6. Timeouts.** Configurable defaults: connect 1 second, response 2 seconds (A-13).

**P-7. Property names.** `docviewer.sales.base-url`, `docviewer.service.base-url`, and the timeout properties. Tests point them at WireMock.

**P-8. Scope.** After approval, implementation adds DTOs, two adapters, client configuration, `docs/external-apis.md`, and WireMock tests. It does not change `SearchDocumentsService`, add a controller, or add a history repository.

## 6. Required dependencies

Already available through the current starters:

- `RestClient` from `spring-web`
- Jackson
- JUnit 5, AssertJ, Mockito

Missing:

- WireMock. Required to simulate status codes, a malformed body, a delay, a dropped connection, and to assert that a failed call was sent once.

Not required for this phase:

- `spring-boot-starter-webflux`
- PostgreSQL, JPA, JDBC, Flyway, Testcontainers
- another HTTP library

## 7. Proposed implementation structure

Only after P-1 through P-7 are approved:

```
infrastructure/sales/SalesDocumentAdapter.java
infrastructure/sales/SalesDocumentResponse.java
infrastructure/service/ServiceDocumentAdapter.java
infrastructure/service/ServiceDocumentResponse.java
infrastructure/config/ExternalApiConfiguration.java
src/test/.../infrastructure/sales/SalesDocumentAdapterTest.java
src/test/.../infrastructure/service/ServiceDocumentAdapterTest.java
docs/external-apis.md
```

Adapter tests build a `RestClient` against WireMock. They do not start PostgreSQL or construct `SearchDocumentsService`.

Coverage for each adapter: mapped fields and list order, HTTP 200 with an empty array, HTTP 500, malformed JSON, a response slower than the response timeout, a closed connection, and exactly one request after a failure.

`domain` and `application` do not import `infrastructure`.

## 8. Identified risks

1. **Client conflict.** WebClient cannot implement `List<Document> findByVin` without `block()` or a rewrite of `SearchDocumentsService`. Both are outside the approved boundaries of this phase.
2. **The external contract is unspecified.** P-2 and P-3 are proposals. Coding them before approval invents the assessment gap that IR-5 records.
3. **404 versus empty success.** P-4 chooses HTTP 200 plus an empty array. Treating 404 as success is the other reading of A-6 and is not adopted.
4. **Deadline overlap.** Aggregation waits 3 seconds. The proposed per-call budget is also 1 second plus 2 seconds. A call that uses the whole budget can still be running when the service marks that source `TIMED_OUT`. Adapter timeouts need to stay inside that budget. This phase does not create the production executor.
5. **One bad item fails the source.** That avoids turning a bad payload into an empty success. Valid siblings in the same payload are dropped with it. Tests should state that.
6. **Spring wiring.** Making `SearchDocumentsService` a bean in this phase fails startup because `SearchHistoryRepository` has no implementation.
7. **Phase names differ.** Aggregation already exists. This phase must not reimplement it.
8. **Stale Gradle metadata.** `.gradle`, `.idea/gradle.xml`, and `docviewer.iml` remain from an earlier Gradle layout. Maven is the build.

## 9. Prerequisites before Step 3.1

1. Approve P-1, or explicitly accept a port and service rewrite. The repository as it stands supports RestClient.
2. Approve or replace P-2, P-3, and P-4.
3. Approve P-6 and P-7.
4. Keep `SearchDocumentsService` unchanged and unwired. Do not implement `SearchHistoryRepository`.
5. Add WireMock when implementation starts, and record why in that change's summary.
6. Leave the domain types unchanged unless an approved field cannot be mapped onto `Document`.

PostgreSQL, Compose, Actuator, and the empty architecture document are gaps. They are not prerequisites for the adapter tests.

## Verdict

The output ports, domain document, and exception types are ready for an adapter.

Step 3.1 is not ready to start. The prompt's WebClient rule conflicts with the synchronous ports and with the engineering rule, and the Sales and Service JSON contracts are proposals. The next action is to approve or replace section 5.
