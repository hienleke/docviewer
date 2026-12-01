# Phase 7.3 report

Timeout alignment, request correlation, MDC propagation, safer search logs, and Actuator health. The synchronous MVC design is unchanged. Circuit breaker, retry, custom metrics, and distributed tracing were not implemented.

## Files

Created:

- `src/main/java/com/keyloop/operate/docviewer/api/RequestCorrelationFilter.java`
- `src/main/java/com/keyloop/operate/docviewer/application/RequestIds.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/config/MdcPropagatingExecutor.java`
- `src/test/java/com/keyloop/operate/docviewer/api/RequestCorrelationFilterTest.java`
- `src/test/java/com/keyloop/operate/docviewer/api/ActuatorHealthTest.java`
- `src/test/java/com/keyloop/operate/docviewer/infrastructure/config/MdcPropagatingExecutorTest.java`
- `docs/phase-7.3-report.md`

Modified:

- `pom.xml` — `spring-boot-starter-actuator` only
- `src/main/resources/application.properties` — HTTP timeouts and health exposure
- `ExternalApiProperties` — fallback read timeout
- `ExternalSourceCall` — failure category and HTTP status, same messages
- `SourceFailureException` — `category` and `httpStatus`
- `SearchDocumentsService` — deadline comment, outcome log, safe failure logs
- `SearchDocumentsConfiguration` — wraps the existing executor
- `ExternalApiConfigurationTest` — budget assertion
- `SearchDocumentsServiceTest` — log-message assertion
- `README.md`
- `docs/resilience-observability-audit.md` — status note only

Domain search rules, response records, ports, adapters, clients, the pool size, the queue, and `AbortPolicy` were not changed.

## Timeouts

| Setting | Before | After |
| --- | --- | --- |
| Connect | `3s` in `application.properties` (fallback `1s`) | `1s` |
| Read | `5s` in `application.properties` (fallback `2s`) | `1500ms` |
| Aggregation deadline | `3s` | `3s` |

One call connects and then reads, so its budget is 2.5 seconds. Sales and Service run at the same time, so the search waits for the slower call, not the sum of both. The deadline stays 3 seconds, leaving about 500 milliseconds for scheduling and building the result. `await` still only completes the `CompletableFuture`. It does not cancel the HTTP request. The class comment says that.

`ExternalApiConfigurationTest` checks the fallback connect plus read is at least 500 milliseconds under `AGGREGATION_DEADLINE`.

## Correlation id

`RequestCorrelationFilter` runs first on each HTTP request.

1. It reads `X-Request-ID`.
2. A value of 1 to 64 characters from `A-Z`, `a-z`, `0-9`, `_`, and `-` is kept. Leading and trailing spaces are removed first. A control character, including CR or LF, rejects the whole header before trim can hide it.
3. A missing or rejected value becomes a random UUID. The rejected text is not logged and not copied onto the response.
4. The chosen value is stored in MDC as `requestId` and set on the response header `X-Request-ID`.
5. `finally` removes that MDC entry, or restores the previous value if the thread already had one.

The VIN is not used as the id.

## MDC propagation

`documentSearchExecutor` is still a `ThreadPoolExecutor` with 2 threads, an `ArrayBlockingQueue` of 8, `AbortPolicy`, and `destroyMethod = "shutdown"`. `SearchDocumentsConfiguration` passes `new MdcPropagatingExecutor(documentSearchExecutor)` into `SearchDocumentsService`.

The wrapper copies the MDC map when the task is submitted. On the worker it saves the map already there, installs the captured map, runs the task, and in `finally` puts the saved map back. An empty captured map clears the worker so a reused thread cannot keep the previous request id. A thrown task still runs `finally`.

## Logging

`SearchDocumentsService` writes one INFO line after the history insert:

```text
document search completed aggregationStatus=... salesStatus=... serviceStatus=... documentCount=... durationMs=... requestId=...
```

Expected source failures are one WARNING and do not include the `RestClient` exception:

```text
SALES source failed category=http_status httpStatus=500 requestId=...
SERVICE source failed category=timeout requestId=...
```

Categories set by `ExternalSourceCall` are `http_status`, `unreachable`, and `unreadable_body`. Adapter failures that already used `SourceFailureException(String)` stay `invalid_payload`. The public messages (`sales returned HTTP 404`, `sales could not be reached`, `sales timed out`) are unchanged. Unexpected exceptions in `call` are still logged with a stack trace. `ApiExceptionHandler` still logs unexpected 500s with a stack trace and still returns the fixed problem body. Document titles and upstream URLs are not part of the outcome or expected-failure lines. A unit test builds a failure whose cause text contains a URL, a VIN, and `secret upstream`, and asserts the log line has none of those.

## Actuator

`spring-boot-starter-actuator` is the only new dependency.

```properties
management.endpoints.web.exposure.include=health
management.endpoint.health.probes.enabled=true
management.endpoint.health.group.liveness.include=livenessState
management.endpoint.health.group.readiness.include=readinessState,db
```

Liveness is `/actuator/health/liveness` and includes only `livenessState`. Readiness is `/actuator/health/readiness` and includes `readinessState` and the JDBC `db` indicator. Sales and Service are not health indicators. `env`, `beans`, and `configprops` are not exposed. `ActuatorHealthTest` closes the Hikari pool and expects liveness to stay UP and readiness to become DOWN, and expects `/actuator/env` to be 404. That class did not run. See tests below.

## Tests

JDK 21.0.12.1. Command for the slice that does not open PostgreSQL, 2026-12-01 00:34 local:

```bash
mvn -Dtest=RequestCorrelationFilterTest,MdcPropagatingExecutorTest,SearchDocumentsServiceTest,ExternalApiConfigurationTest,DocumentSearchControllerTest,DocumentSearchMapperTest test
```

43 tests, 1 failure, 0 errors.

| Class | Result |
| --- | --- |
| `RequestCorrelationFilterTest` | 5 passed. Missing id is a UUID, a valid id is echoed, CR/LF and over-long values are replaced, MDC is cleared after success and after a filter-chain exception |
| `MdcPropagatingExecutorTest` | 2 passed. Both ports saw `req-shared` on one reused worker. The next task on that worker saw no id, including after a task that threw |
| `SearchDocumentsServiceTest` | 14 passed, including the log-line test. The log captured during the MDC test was `document search completed aggregationStatus=SUCCESS salesStatus=SUCCESS serviceStatus=SUCCESS documentCount=0 durationMs=0 requestId=req-shared` |
| `ExternalApiConfigurationTest` | 6 passed, including connect `1s` plus read `1500ms` inside the 3 second deadline with at least 500 milliseconds to spare |
| `DocumentSearchMapperTest` | 3 passed |
| `DocumentSearchControllerTest` | 12 passed, 1 failed |

The controller failure is `anInvalidVinIsRejectedBeforeTheSearch`: status 400 expected, 500 actual. `Vin` currently uses `^[A-Z0-9]+$`, with the 17-character pattern commented out, so `1HGCM82633A00435I` is accepted and the unstubbed search becomes a 500. This phase did not change `Vin`. The same failure was already present in the suite run on 2026-11-30.

`mvn test` was started three times. Each one stopped in `DocviewerApplicationTests` at `Container postgres:16-alpine is starting` and did not print `started` or a Surefire summary. The container stayed in Docker state `Created`. The first attempt did the same with `testcontainers/ryuk:0.12.0`. Later attempts set `TESTCONTAINERS_RYUK_DISABLED=true` and still stopped on Postgres. Those runs were killed. Because of that, these classes were not executed in this phase:

- `ActuatorHealthTest`
- `ExternalDocumentAdapterTest`
- `SearchDocumentsPersistenceIntegrationTest`
- `JdbcSearchHistoryRepositoryTest`
- `SearchHistorySchemaTest`
- `OpenApiDocumentationTest`
- `DocviewerApplicationTests`

So liveness, readiness, the in-process WireMock adapter tests, and the Testcontainers persistence tests were not verified by a completed `mvn test` in this phase.

## Limitations

- The aggregation deadline does not stop the socket. A call that passes the deadline can still hold its worker until the 1 second connect timeout or the 1.5 second read timeout ends.
- Expected-failure logs omit the stack. Unexpected errors still log the exception, and a database error can include the VIN inside the driver message.
- There is no metric, trace id, retry, or circuit breaker.
- `docs/external-api-contracts.md` still describes a 2 second response timeout. The running value is 1.5 seconds.
- The full Maven suite could not be completed in this environment because Testcontainers did not finish starting PostgreSQL.

## Not implemented

This phase did not add a circuit breaker, retry, Micrometer meters, Prometheus, Grafana, Jaeger, Zipkin, OpenTelemetry, WebFlux, or WebClient. The search executor was not split.
