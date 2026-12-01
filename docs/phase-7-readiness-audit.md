# Phase 7.0 – Production Readiness Audit

Read-only review. No source, test, configuration, dependency, migration, or README file was changed. Maven was not run. The last executed suite, from 2026-11-30T19:07:58+07:00, was 79 tests, 0 failures, 0 errors, 0 skipped, `BUILD SUCCESS`.

## 1. Executive summary

The backend does what the assessment asks of the running service. One VIN search calls Sales and Service together through `RestClient`, returns one document list with a source on every item, stores one search-history row in PostgreSQL, and exposes that behavior as `GET /api/v1/vehicles/{vin}/documents`. Failures are classified, history failures are not hidden, and the client does not receive exception text.

No Critical or High defect was found in that path. Two High gaps are submission deliverables, not runtime defects: `docs/architecture.md` is still a list of headings, and the README has no AI collaboration narrative. Those are AC-8 and AC-9.

The pool has 2 threads and a queue of 8. That is enough for one search’s two calls, plus queued work. A full queue rejects a task with `AbortPolicy`. That is an operational limit, not an assessment failure. Retries should not be added. The current rule is one attempt per source.

## 2. Current architecture assessment

The application is a modular monolith.

| Layer | What is actually wired |
| --- | --- |
| API | `DocumentSearchController` depends on `SearchDocumentsUseCase`. `Vin.parse` validates the path. `FAILED` becomes HTTP 502. Other results become HTTP 200. |
| Application | `SearchDocumentsService` submits both ports with `CompletableFuture.supplyAsync` on an injected executor, waits once, then saves `SearchHistory`. |
| Domain | `Vin`, `Document`, `SourceStatus`, `AggregationStatus`, and `DocumentSearchResult`. No Spring, JDBC, or external DTO imports. |
| Infrastructure | Two `RestClient` beans, `JdbcSearchHistoryRepository`, Flyway `V1__create_search_history.sql`, and `SearchDocumentsConfiguration`. |

`RestClient` is the HTTP client. The JDK request factory sets the connect timeout on `HttpClient` and the response timeout as the read timeout. `CompletableFuture` is the concurrency mechanism. The production executor is a `ThreadPoolExecutor` of 2 threads, an `ArrayBlockingQueue` of 8, and `AbortPolicy`. Threads are named `document-search-N` and are daemon threads. Spring calls `shutdown` on that bean when the context closes.

PostgreSQL is reached through Spring JDBC `JdbcClient`. Flyway runs the single migration at startup. There is no JPA, R2DBC, WebFlux, actuator, metrics registry, or retry library.

## 3. Findings

### A. External API integration

| Check | Evidence | Result |
| --- | --- | --- |
| Connect and response timeouts | `ExternalApiProperties` defaults to 1s and 2s. `ExternalApiConfiguration.requestFactory` passes both to the JDK factory. `ExternalApiConfigurationTest` reads them back. | Present |
| HTTP errors | `ExternalSourceCall` maps `RestClientResponseException` to `SourceFailureException` with the status code only. `http404And500FailTheSourceOnce` asserts one attempt. | Present |
| Connection refused or reset | A `ResourceAccessException` that is not a timeout becomes `SourceFailureException`. `aResetConnectionIsAFailureAndIsNotRetried` covers a reset. A live call on 2026-11-30 with nothing on ports 8081 and 8082 returned HTTP 502 and both statuses `FAILED`. | Present |
| Malformed JSON and a missing field | `malformedJsonAndMissingFieldsFailTheSource` fails the whole source. | Present |
| Empty body | HTTP 200 and an empty array is success. A null list is a source failure. | Present |
| Other status codes | Any `RestClientResponseException`, including 404, fails that source. 404 is not an empty success. | Present |
| Body leakage to the client | The wrapper message is `sales returned HTTP 404` or `sales could not be reached`. The API maps a contained source failure into the result, not into the HTTP body. | Client response is safe |
| Request still running after the aggregation deadline | `await` records `TIMED_OUT` with `complete`. It does not cancel the future or the HTTP call. The worker stays in `RestClient` until the connect or read timeout. Those timeouts are the same 1s and 2s that the 3s deadline was built from. | Bounded, not cancelled |
| Retries | No retry loop. Adapter tests assert one HTTP call. | Do not add retries |

The cause attached to `SourceFailureException` can still carry the upstream body’s text, and `SearchDocumentsService.call` logs that exception. The HTTP response does not. That is a Low logging concern, not a client leak.

Severity: Low. Component: `ExternalSourceCall`, `SearchDocumentsService.call`. Optional. The assessment’s client-facing rule, NFR-6, is already met.

### B. Concurrency and aggregation

`search` submits Sales, then Service, then waits on `allOf` for one deadline. `callsBothPortsConcurrently` requires both ports to be inside `findByVin` at the same time, using a pool of 2. The production bean passes `AGGREGATION_DEADLINE`, which is 3 seconds.

On `TimeoutException`, `complete(TIMED_OUT)` does not replace a future that has already finished. `deadlineDoesNotDiscardASourceThatAlreadySucceeded` locks that. `join` after that wait does not block. Document order is Sales then Service in `DocumentSearchResult.documents`. It does not depend on which call returns first.

`InterruptedException` restores the interrupt flag on the request thread and throws `IllegalStateException`. The worker threads are not interrupted. The API then returns the fixed HTTP 500. There is no test for this path.

`Error` thrown by a port is not caught by `call`. `allOf` then fails the whole search as `IllegalStateException`, and history is not saved. `RuntimeException` from one port fails only that source. That split is already the implemented rule.

The application timeout and the HTTP call are different. The service stops waiting. The JDK client stops the socket when its own timeout fires. Nothing in this code sends a cancellation to a request that is still inside the timeout window.

Severity of the non-cancellation: Low, and accepted. The worker’s wait is capped by the client timeouts that the deadline was calculated from. Cancelling the socket would be an optional improvement, not an assessment requirement. `CompletableFuture.cancel` would not by itself abort a blocking `RestClient` call.

### C. Executor lifecycle

`SearchDocumentsConfiguration` creates the only production executor. Two threads can run the two calls of one search. Eight queued tasks are four more searches waiting behind them. The ninth waiting task is rejected by `AbortPolicy`.

`CompletableFuture.supplyAsync` calls `Executor.execute` before returning. If the first task of a search is accepted and the second is rejected, `RejectedExecutionException` leaves `search` before `await` and before `save`. The accepted task still runs. The client receives HTTP 500, not a one-source result. There is no test for a saturated executor.

Spring destroys the bean with `shutdown`. That stops new tasks and does not interrupt a call already in `RestClient`. The threads are daemon threads, so the JVM can exit without waiting for them. A context close therefore does not guarantee that an in-flight HTTP call finishes. For this process lifetime that is acceptable.

Severity: Medium for saturation, Low for shutdown. Component: `SearchDocumentsConfiguration`, `SearchDocumentsService.search`. Operational, not required by the assessment. NFR-1 says the design must account for concurrent searches and sets no throughput target. The smallest response is to state the limit: one search uses both threads, four more can wait, and a full queue fails the search that could not enqueue both tasks. Raising the pool is optional and should stay a fixed number of threads, not an unbounded pool.

### D. Persistence

`@Transactional` is on `JdbcSearchHistoryRepository.save` only. The insert runs after both HTTP calls. A `DataAccessException` is not caught, so the search does not return a success. The controller turns it into HTTP 500 without the database message. `persistenceFailurePropagatesFromTheWiredService` and `historyFailurePropagates` cover that.

HikariCP comes from `spring-boot-starter-jdbc`. `application.properties` sets the URL, user, and password, and no pool size. Boot’s default maximum is 10. A search holds a connection only for the insert, so the external wait does not pin a connection. There is no JDBC socket or statement timeout. A database that accepts the TCP connection and then stalls can block the request thread. That is a Low operational gap. It is not required for the assessment.

Flyway applies `V1__create_search_history.sql` on startup. If PostgreSQL is down, the application does not finish starting. The table checks the VIN pattern, the three status names, a non-negative count, and a zero count when neither source succeeded. `searched_at` is `timestamptz`, written as a UTC `OffsetDateTime`. The index on `(vin, searched_at desc)` is not used: the port has no query. It does not change the save path. Leave it.

Do not add document storage. AC-19 stores history only.

### E. REST API

`Vin.parse` is the only VIN check. Invalid input is HTTP 400 and does not call the use case. `SUCCESS` and `PARTIAL_SUCCESS`, including two empty lists, are HTTP 200. Every `FAILED` aggregation, including two timeouts, is HTTP 502 with both source statuses and no document array. Unexpected runtime failures and persistence failures are the same HTTP 500 problem body. Unknown routes stay 404 and the wrong method stays 405, using Spring’s response rather than the search problem body. That split was intentional in Phase 6.2.1.

OpenAPI 3.1.0 from `/v3/api-docs` lists this operation and responses 200, 400, 500, and 502. `OpenApiDocumentationTest` checks that. Swagger UI is reachable. The 502 example includes `salesStatus` and `serviceStatus`; the generated `ProblemDetail` schema does not declare those two extension fields. The example is the accurate contract. Low documentation gap.

Each accepted GET starts a new search and inserts a history row. The assessment asks for a search the reviewer can call. It does not require a safe or idempotent GET. The README states the side effect. This is consistent with the approved contract. No change.

Concurrent HTTP load is the executor limit in section C. The controller adds no second pool.

### F. Observability

What exists:

- `SearchDocumentsService` logs a source timeout, a source failure, a null list, an unexpected source exception, and an aggregation deadline.
- `ApiExceptionHandler` logs the exception for an HTTP 500 and does not copy it into the response.
- Startup logs include Flyway and Hikari.

What does not exist:

- No `spring-boot-starter-actuator`. There is no `/health`, no liveness or readiness, and no database health indicator.
- No Micrometer registry and no application metrics.
- No request or correlation id. Nothing puts a VIN or a request id into a mapped diagnostic context.
- No timing log for the search or for each external call beyond the timeout warning.

A-14 asked for a request id, timings, and a health signal that includes the database. That assumption is not implemented. AC-8 asks the design document to describe the observability approach. The running process does not need a tracing product for the assessment. Adding actuator would be an optional production change, not a submission requirement by itself.

### G. Testing

Covered by the current tests: VIN rules, document and aggregation rules, adapter mapping, HTTP 404 and 500, malformed JSON, null and oversized lists, connection reset, response timeout, connect timeout, one attempt only, partial and total failure, concurrent entry into both ports, the shared deadline, a finished source kept after the other times out, history failure, PostgreSQL round-trip, schema checks, the Spring-wired service, the HTTP contract, and the OpenAPI document.

Not covered:

- Executor saturation and `RejectedExecutionException`.
- An interrupted request thread.
- A JDBC call that stalls rather than failing immediately.
- A load test. None is required.

`overallDeadlineTimesOutSourcesThatHaveNotFinished` waits on a real 1 second deadline inside a 4 second test limit. It is timing-sensitive. The last full run passed it. It is not evidence of a current failure.

`JdbcSearchHistoryRepositoryTest` and the persistence integration test rename `search_history` and restore it. Surefire is not configured to run classes in parallel, so they do not collide today. Parallel execution would make that unsafe.

## 4. Severity and evidence

| Severity | Finding | Evidence | Why it matters | Action | Required? |
| --- | --- | --- | --- | --- | --- |
| High | System design document is headings only | `docs/architecture.md` | AC-8 is an assessment deliverable | Write the diagram, roles, data flow, technology choices, and observability approach | Yes, for submission |
| High | README has no AI collaboration narrative | `README.md` has setup and API instructions only | AC-9 requires that narrative | Add it to the README | Yes, for submission |
| Medium | A full executor queue fails a search after one of its tasks may already have been accepted | `SearchDocumentsConfiguration` pool of 2, queue of 8, `AbortPolicy`; `supplyAsync` submits before `await` | Under overlap, one call can keep running while the client receives HTTP 500 and no history row | Document the limit. Increase the fixed pool only if more than one search must overlap | Optional |
| Low | Aggregation timeout does not cancel the HTTP call | `SearchDocumentsService.await` uses `complete`, not `cancel` | A slow call holds a worker until the RestClient timeout | Keep it. The 1s and 2s client timeouts bound that wait | Accepted |
| Low | No health, metrics, or request id | No actuator or Micrometer dependency; no MDC | A-14 is unimplemented. Operators cannot see dependency health | Describe the choice in the design document. Add actuator only if a health endpoint is wanted | Optional |
| Low | Server logs can include an upstream body | `call` logs `SourceFailureException`, whose cause may be `RestClientResponseException` | Log readers may see a response body. API clients do not | Leave the client mapping. Avoid logging the cause if log content becomes a concern | Optional |
| Low | No JDBC statement timeout | No `socketTimeout` or Hikari override in `application.properties` | A stalled database blocks the request thread after the external calls | Set a statement timeout only if that hang is in scope | Optional |
| Low | OpenAPI schema for 502 does not list the status extensions | Examples in `DocumentSearchController`; schema is `ProblemDetail` | A generated client might miss `salesStatus` and `serviceStatus` | Add the two properties to the documented schema if a generated client is needed | Optional |

No Critical finding.

## 5. Assessment requirement gaps

| Item | Status |
| --- | --- |
| AC-1 through AC-7 | Met by the service, the adapters, the API, the README request, and the tests |
| AC-8 | Not met. `docs/architecture.md` has headings and no body |
| AC-9 | Partly met. Build, run, and test instructions are in the README. The AI collaboration narrative is absent |
| AC-10 through AC-19 | Met by the implementation and the tests. These are adopted assumptions, not extra assessment features |
| Video | Outside this repository. Still required by the assessment brief as a presentation |

The functional backend is not the missing piece for submission. The design document and the narrative are.

## 6. Correctness and operational risks

Correctness of the implemented rules holds for the tested paths: parallel calls, one deadline, partial results, total failure as an error, history after both calls, history failure as an error, and no retry.

Operational risks that are real and bounded:

- More overlapping searches than the pool and queue can hold produce HTTP 500 for the search that was rejected.
- A timed-out search still occupies a worker until the HTTP client times out.
- Shutdown does not wait for that worker.
- A stalled database can block the request after the external calls have finished.

None of these change the result of a single search against the two mocks.

## 7. Prioritized remediation plan

1. Fill `docs/architecture.md` for AC-8. Include one diagram, the component roles, the request flow, why MVC, RestClient, JDBC, and PostgreSQL were chosen, and the observability choice. Do not add a framework to satisfy the document.
2. Add the AI collaboration narrative to `README.md` for AC-9. Do not remove the setup instructions.
3. Record the executor limit next to the concurrency section of that design: 2 threads, queue of 8, `AbortPolicy`. Change the numbers only if a review requires more than one search in flight.
4. Leave RestClient, JDBC, and the single history table in place. Do not add retries, WebClient, JPA, R2DBC, Kafka, or Redis.
5. Add Spring Boot Actuator health only if a database health signal is explicitly wanted. It is not required to complete AC-8 if the document says health is not enabled.

## 8. Recommended test additions

Add a test only if the executor behavior is changed. If it stays as it is, a single test that fills the pool and queue and expects `RejectedExecutionException` would lock the current limit. It is optional.

Do not add a retry test that expects a second call. The existing adapter tests already assert one attempt.

No new test is required for AC-8 or AC-9. Those are documents.

## 9. Accepted risks

- The aggregation deadline does not cancel the socket. RestClient timeouts release the worker.
- GET writes a history row on every accepted search.
- The history index is unused because the port has no read method.
- HTTP 404 and 405 keep Spring’s error body.
- Daemon workers may be abandoned on process exit after `shutdown`.
- Upstream response text may appear in server logs and does not appear in the API body.
- No retries.

## 10. Verdict

The running service is ready to demonstrate the assessment scenario. It is not ready for final submission until AC-8 and AC-9 are completed. No production-code remediation is required before that documentation. Do not start a remediation phase for retries, a new HTTP stack, or a different database access style.
