# Resilience and observability audit

The findings below are the audit as written. A later change implemented timeout alignment, the `X-Request-ID` correlation id, MDC propagation onto the existing search executor, safer outcome logs, and Actuator liveness plus database readiness. Circuit breaker, retry, custom metrics, and distributed tracing were not added. See `docs/phase-7.3-report.md`.

Read-only audit of the running backend. No source, test, configuration, dependency, Compose file, or other document was changed.

The service is a synchronous Spring MVC application. Sales and Service are called together with `CompletableFuture` on one bounded pool, then one history row is inserted. That shape is enough for this assessment. The gaps below are observability and a timeout mismatch, not a reason to adopt WebFlux, retries, or a circuit breaker.

## 1. Executive summary

Partial failure already works. Each source is classified as success, failure, or timeout, and one failed source does not discard the other. HTTP connect and read timeouts exist. The pool is bounded and rejects extra work.

What is missing is the ability to see that behavior in production: no correlation id, no metrics, no traces, and no application health endpoint. The aggregation deadline is 3 seconds while the configured read timeout is 5 seconds, and a timed-out call is not cancelled, so a slow source keeps a worker after the API has already moved on.

Do not add Resilience4j retry or a circuit breaker for this assessment. Do not make Sales or Service availability a liveness check.

## 2. Current implementation

| Capability | Status | Where it actually is |
| --- | --- | --- |
| Logging | Partial | `System.Logger` in `SearchDocumentsService` and `ApiExceptionHandler`. Spring Boot’s default Logback pattern. No `logback-spring.xml`. |
| Correlation | Missing | No MDC filter, no request id, no trace id in the log pattern. |
| Metrics | Missing | `pom.xml` has no Actuator and no Micrometer dependency beyond whatever Boot pulls transitively and does not expose. No meters are registered. |
| Tracing | Missing | No Micrometer Tracing, no OpenTelemetry, no `ObservationRegistry` use. |
| HTTP timeouts | Implemented | `ExternalApiProperties`, applied by `ExternalApiConfiguration` to both `RestClient` beans. |
| Aggregation deadline | Implemented, misaligned | `SearchDocumentsService.AGGREGATION_DEADLINE` is 3 seconds. `application.properties` sets connect 3 seconds and read 5 seconds. |
| Bulkhead | Partial | One `ThreadPoolExecutor` in `SearchDocumentsConfiguration`: 2 threads, queue 8, `AbortPolicy`. Shared by both sources. |
| Cancellation | Missing | `await` completes a future on deadline. It does not cancel the HTTP call. |
| Error classification | Implemented | `ExternalSourceCall` maps HTTP errors, connect failures, timeouts, and unreadable bodies. No retry. |
| Circuit breaker | Missing, and not justified now | No Resilience4j dependency or breaker code. |
| Retry | Missing, and should stay missing | No retry loop in `ExternalSourceCall` or the clients. |
| Application health | Missing | No Actuator. Compose health checks cover the Postgres and WireMock containers only. |

## 3. Findings

### Logging

`SearchDocumentsService.call` logs a warning with the source name for `SourceTimeoutException` and `SourceFailureException`, and an error for a null list or an unexpected runtime exception. `await` logs a warning when the 3 second deadline fires. `ApiExceptionHandler.searchFailed` logs `document search failed` plus the exception for unexpected 500s, and does not put that exception text in the response.

There is no log line for a successful search, and `sourcesUnavailable` does not log the 502. A partial failure is one warning on `document-search-*`. The other source is silent. The two warnings are not tied to the Tomcat thread `nio-8080-exec-*` or to each other. The default pattern keeps 15 characters of the thread name, so `document-search-1` is printed as `cument-search-1`.

Logs are plain text. Boot’s Logback is on the classpath through `spring-boot-starter-web`. Nothing sets `logging.structured.format.console`. `System.Logger` is bridged into that pattern after startup; a live run already printed these warnings in the Boot format.

`ExternalSourceCall` builds a message without the response body (`sales returned HTTP 404`, `sales could not be reached`, `sales timed out`). The log call still passes the exception. A live 404 printed `404 Not Found: ""Not found""`, so the upstream body was in the stack trace. A connection failure printed the full URL, including the VIN: `http://localhost:8081/vehicles/1HGCM82633A004352/documents`. VIN is not a metric label today. It is an identifier in the history table and in that exception text.

Invalid VIN is not logged. That path returns 400 before either source is called.

### Metrics

No application metric is recorded. These are the meters worth adding later, with low-cardinality tags only. Do not tag VIN, request id, or correlation id.

| Meter | Type | Tags |
| --- | --- | --- |
| `http.server.requests` | timer | Boot’s default once Actuator is present: `method`, `uri` (the template, not the raw VIN), `status`, `outcome` |
| `docviewer.search` | counter | `outcome`: `SUCCESS`, `PARTIAL_SUCCESS`, `FAILED` |
| `docviewer.source` | timer and counter | `source`: `sales` or `service`; `result`: `success`, `failure`, `timeout` |
| `docviewer.executor` | gauges | `active`, `queued`, `pool.size`; counter `rejected` |

`http.server.requests` does not show which source failed. The custom meters are what make partial failure visible. `ThreadPoolExecutor` is not auto-instrumented. `AbortPolicy` throws and does not increment a counter unless a wrapper records the rejection.

### Tracing

Nothing creates a span. A trace of one search would need four spans: the incoming `GET /api/v1/vehicles/{vin}/documents`, `SearchDocumentsService.search`, the Sales `RestClient` call, and the Service `RestClient` call, then the JDBC insert. Spring MVC, `RestClient`, and the JDBC pool can emit those observations on the servlet thread without WebFlux.

`supplyAsync` on a plain `Executor` does not copy the observation or MDC onto `document-search-*`. Child spans would start a new trace unless the executor is wrapped. That wrapping is the whole tracing change. An OpenTelemetry collector, Jaeger, or Zipkin is not required to put a trace id in the log line.

### Timeouts and isolation

`ExternalApiProperties` falls back to 1 second connect and 2 seconds read when the properties are absent. `application.properties` currently overrides both to 3 seconds and 5 seconds. `ExternalApiConfiguration` passes those durations into the JDK client used by `salesRestClient` and `serviceRestClient`.

`AGGREGATION_DEADLINE` is a fixed `Duration.ofSeconds(3)`. The class comment still says the budget is 1 second to connect and 2 seconds to read. That comment does not match the properties file. A call that connects and then takes 4 seconds is marked `TIMED_OUT` at 3 seconds, while the worker stays inside `RestClient` until the 5 second read timeout. `sales.complete(SourceResult.timeout(...))` does not interrupt a future that is already running, and nothing calls `cancel`. With 2 threads, two slow calls occupy the whole pool after the HTTP response has been decided.

`SearchDocumentsServiceTest` covers a deadline that must not discard a source that already finished. It does not cover thread release. `ExternalDocumentAdapterTest` covers a reset connection, an HTTP error, and a delayed response under a 400 millisecond test timeout.

`RejectedExecutionException` from `AbortPolicy` leaves `search()` on the Tomcat thread. The handler turns it into the generic 500. If the first `supplyAsync` was accepted and the second is rejected, the first HTTP call keeps running and no history row is written. There is no saturation test. Five searches can occupy the pool (2 running and 8 queued). The next submission is rejected.

Daemon threads plus `destroyMethod = "shutdown"` do not wait for in-flight HTTP calls on process exit. That is acceptable here.

### Circuit breaker

Not present. It should not be added for this assessment.

The useful case for a breaker is a source that accepts the TCP connection and then hangs, because that holds a scarce worker. Connection refused is already fast and becomes `FAILED` without a breaker. The demo failures are per VIN (HTTP 500 for `1HGCM82633A004351` on Sales, `1HGCM82633A004353` on Service). A breaker that counts every `SourceFailureException` would open after a few of those VINs and then fail a healthy VIN. Timeouts and connection failures are the only signals that mean the dependency is unhealthy. HTTP 404 and a body that cannot be parsed are not.

If a breaker is added later, use two breakers, `sales` and `service`, inside the adapters so `SearchDocumentsService` still runs the other call. Count only connect failures and timeouts. A starting point that matches this traffic, not a production SLO: sliding window of 10 calls, minimum 5 calls, failure rate 50 percent, open for 30 seconds, one permitted call in half-open. An open call throws `SourceFailureException` so the outcome stays `FAILED` and the other source is unchanged. State transitions belong on the breaker meter (`state`: `closed`, `open`, `half_open`) and a single log line. They must sit inside the same 3 second deadline: an open circuit returns immediately and does not start a read that can outlive the deadline.

### Retry

Do not retry.

GET is idempotent, and that is not a reason to retry here. The read timeout is 5 seconds and the aggregation deadline is 3 seconds, so a second attempt cannot finish inside the budget. Retrying connection failures or HTTP 500 against a source that is already failing occupies the only shared workers and doubles the load. HTTP 4xx, including 404, is not retryable. The existing recovery is partial success: return the source that worked.

### Health

`compose.yaml` checks Postgres with `pg_isready` and each WireMock container with `GET /__admin/health`. Those checks do not tell a caller whether this JVM is up or whether Hikari can borrow a connection.

There is no `/actuator/health`. A later Actuator setup should be:

| Endpoint | Include | Exclude |
| --- | --- | --- |
| Liveness | Process is up (`ping`) | Database, Sales, Service |
| Readiness | `ping` and the JDBC `DataSource` | Sales and Service |

Sales or Service being down is a search outcome (`PARTIAL_SUCCESS` or `FAILED`), not a reason to restart the process or to remove it from every probe. A separate, non-readiness indicator can ping the two base URLs if an operator wants that signal.

## 4. Risks

| Risk | Severity | Why it matters here |
| --- | --- | --- |
| Read timeout (5s) is longer than the aggregation deadline (3s), and the HTTP call is not cancelled | Medium | A slow source keeps one of the two workers after the request has already been classified. |
| The two source logs cannot be tied to one request | Medium | Under more than one concurrent search, a partial failure cannot be reconstructed from the log. |
| Logged exception causes include the upstream body and the VIN | Medium | `ExternalSourceCall` avoids the body in its own message. The stack trace does not. |
| Shared pool, `AbortPolicy`, no rejection metric | Medium | One hung source reduces capacity for the other. A full queue becomes a generic 500 and can leave one call running with no history row. |
| No metrics or traces | Low | The demo can be explained from the HTTP response and `search_history`. It cannot be graphed or followed across threads. |
| No application liveness or readiness | Low | Container health is not this process’s health. The database failure already becomes HTTP 500. |
| Stale deadline comment (1s + 2s) | Low | The constant is 3 seconds. The properties are 3 seconds and 5 seconds. |

No risk here is a reason to replace `RestClient` or `CompletableFuture`.

## 5. Recommended shape

Stay on Spring MVC and the current hexagonal split.

- Logging: one INFO line at the end of `search` with `aggregationStatus`, `salesStatus`, `serviceStatus`, and `documentCount`. Log the VIN there if an operator needs to find the history row. Do not log document bodies. Log source failures with source name, outcome, and HTTP status only. Do not pass the `RestClient` exception to the logger, because its message carries the body and the URL.
- Correlation: a servlet filter sets MDC `requestId`. The search executor copies MDC onto its threads. Add `%X{requestId}` to the pattern. That is enough for this codebase. Structured JSON (`logging.structured.format.console`) can wait until a log collector exists.
- Metrics: `spring-boot-starter-actuator` and the four meters in the table above. Expose Prometheus only if something will scrape it.
- Tracing: `micrometer-tracing-bridge-otel` so the log pattern can include `%X{traceId}`. Wrap `documentSearchExecutor` so the Sales and Service spans stay on the inbound span. Do not add a collector, WebClient, or WebFlux for this.
- Timeouts: make the read timeout shorter than `AGGREGATION_DEADLINE`, and keep connect plus read within that deadline. Restore the class comment so it matches the numbers. Cancelling the JDK request is optional after the timeouts agree.
- Bulkhead: keep one pool for the assessment. Document 2 threads, queue 8, and the rejection behavior. Split Sales and Service into two pools only after a slow source is observed taking both threads.
- Circuit breaker and retry: do not add them. Record that decision next to the timeout settings.
- Health: Actuator liveness is `ping`. Readiness is `ping` plus the database. Sales and Service stay out of both groups.

## 6. Implementation order

1. Align the read timeout with the 3 second deadline and correct the comment in `SearchDocumentsService`. This is the only change that affects runtime protection.
2. Add the request id, copy it onto the search executor, and log one outcome line without the upstream body.
3. Add Actuator. Liveness is the process. Readiness is the process and PostgreSQL.
4. Register the search, source, and executor meters, including rejected tasks.
5. Add Micrometer Tracing so those same log lines gain a trace id, with the executor wrapped so the parallel calls stay on that trace.

Steps 1–3 are small and match the code that exists. Steps 4–5 are justified only if a reviewer will look at metrics or a trace. None of them require a new architectural style.

## 7. Do not implement for this assessment

- Resilience4j retry, or any hand-written retry around `RestClient`.
- A circuit breaker that counts HTTP 500 or 404. The mocks fail per VIN on purpose.
- WebFlux, WebClient, or reactive types, including for tracing.
- A second deployable, a message broker, or Redis.
- VIN, correlation id, or request id as metric tags.
- Sales or Service health as a liveness or readiness condition.
- Jaeger, Zipkin, or an OpenTelemetry collector as part of `compose.yaml`.
- A separate bulkhead pool, unless step 1 still leaves both threads stuck on one source.
- JSON logging as a requirement for the submission.

## 8. Recommendation

**Implement next, in a follow-up change:** timeout alignment, a request id shared by the two source logs, one outcome log that does not include response bodies, and Actuator liveness plus database readiness.

**Document only, which this audit does:** metric names and tags, the shared executor’s limit, and the decision to skip retry and circuit breakers.

**Defer:** Micrometer Tracing beyond a log correlation id, an OpenTelemetry collector, Prometheus scraping, independent Sales and Service pools, and any breaker. Revisit the breaker only if a source hangs often enough to occupy the two workers after the timeouts are aligned.
