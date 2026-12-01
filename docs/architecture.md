# System Design

Unified Document Viewer, Keyloop Scenario D, backend track. This document describes the design that is in the source tree, then the changes that are deliberately not in it.

The current build is one Spring Boot process. It is sized for the assessment and for a local demo. It has not been load-tested, and the executor below is not a production capacity setting.

## 1. Scope

Implemented:

- `GET /api/v1/vehicles/{vin}/documents`
- VIN validation before any outbound call
- Concurrent Sales and Service calls, then one merged list
- Partial success, total failure, and per-source timeout
- One PostgreSQL history row per accepted search
- Request id on the HTTP response and in log lines
- Liveness and readiness probes

Not implemented:

- A user interface
- Authentication or authorization
- A query API for search history
- Retry, circuit breaker, cache, message broker
- Custom business metrics, distributed tracing, Prometheus, or Grafana
- More than one application replica

Sales and Service in local development are WireMock. The assessment does not publish an official payload. The JSON fields in the adapters and in `mock-services/` are the contract this code implements. That contract is an assumption about the external systems, not a vendor specification.

## 2. Style

Modular monolith, hexagonal boundaries.

| Layer | Depends on | Does not depend on |
| --- | --- | --- |
| `domain` | Java types in the domain | Spring, JDBC, HTTP |
| `application` | Domain and its own ports | RestClient, SQL, servlet types |
| `api` | `SearchDocumentsUseCase` and domain results | Adapter classes |
| `infrastructure` | Ports and domain models | Being called by the domain |

External response records stay in `infrastructure.sales` and `infrastructure.service`. The use case sees `Document` and `SourceResult` only.

```mermaid
flowchart LR
    caller[Caller]
    filter[RequestCorrelationFilter]
    api[DocumentSearchController]
    useCase[SearchDocumentsService]
    sales[SalesDocumentAdapter]
    service[ServiceDocumentAdapter]
    history[JdbcSearchHistoryRepository]
    salesApi[Sales API]
    serviceApi[Service API]
    db[(PostgreSQL)]

    caller --> filter --> api --> useCase
    useCase --> sales --> salesApi
    useCase --> service --> serviceApi
    useCase --> history --> db
```

`SearchDocumentsUseCase` is the only inbound port. `SearchDocumentsService` is its implementation. There is not a second aggregation component behind it.

## 3. Components

| Component | Responsibility |
| --- | --- |
| `RequestCorrelationFilter` | Sets `X-Request-ID` and the MDC key `requestId` |
| `DocumentSearchController` | Parses the VIN, calls the use case, maps HTTP 200 or HTTP 502 |
| `ApiExceptionHandler` | HTTP 400 for an invalid VIN, HTTP 503 when the search pool is exhausted, HTTP 500 for an unexpected failure |
| `Vin` | Trim, uppercase, and the 17-character rule |
| `SearchDocumentsService` | Submits both ports, waits, builds the result, then saves history |
| `SalesDocumentAdapter`, `ServiceDocumentAdapter` | Map one external payload into domain documents and set the source |
| `ExternalSourceCall` | Map HTTP, connection, and body failures onto domain exceptions |
| `JdbcSearchHistoryRepository` | Insert one row inside its own transaction |
| `SearchDocumentsConfiguration` | Build the bounded executor and the service |

`DocumentSearchResult.aggregationStatus()` derives the outcome. It is not stored.

| Sales | Service | Aggregation | HTTP |
| --- | --- | --- | --- |
| `SUCCESS` | `SUCCESS` | `SUCCESS` | 200 |
| `SUCCESS` | `FAILED` or `TIMED_OUT` | `PARTIAL_SUCCESS` | 200 |
| `FAILED` or `TIMED_OUT` | `SUCCESS` | `PARTIAL_SUCCESS` | 200 |
| both not `SUCCESS` | both not `SUCCESS` | `FAILED` | 502 |

An empty list on `SUCCESS` stays success. Documents from the unsuccessful source are omitted. Documents from the successful source are kept, with Sales documents first.

## 4. Request flow

```mermaid
sequenceDiagram
    participant Client
    participant Filter as RequestCorrelationFilter
    participant API as DocumentSearchController
    participant App as SearchDocumentsService
    participant Sales
    participant Service
    participant DB as PostgreSQL

    Client->>Filter: GET /api/v1/vehicles/{vin}/documents
    Filter->>API: X-Request-ID in MDC
    API->>API: Vin.parse
    alt invalid VIN
        API-->>Client: 400 problem+json
    else valid VIN
        par both tasks submitted before the wait
            App->>Sales: GET /vehicles/{vin}/documents
        and
            App->>Service: GET /vehicles/{vin}/repair-orders
        end
        App->>DB: insert search_history
        alt both sources unsuccessful
            API-->>Client: 502
        else at least one SUCCESS
            API-->>Client: 200
        end
    end
```

The insert runs only after both calls have produced a `SourceResult`. `@Transactional` is on `JdbcSearchHistoryRepository.save` only. The Sales and Service HTTP calls are outside that transaction. If the insert throws, the exception leaves the use case and the client receives HTTP 500. The search is not reported as saved.

An invalid VIN throws `InvalidVinException` from `Vin.parse` on the controller thread. `search` is not called.

## Target System Architecture

```mermaid
flowchart TB
    Client[Client]

    Gateway[API Gateway]
    LB[Load Balancer]

    subgraph APP["Application Layer - Kubernetes"]
        Pod1[Spring Boot Pod 1]
        Pod2[Spring Boot Pod 2]
        Pod3[Spring Boot Pod 3]
        HPA[Horizontal Pod Autoscaler]
    end

    subgraph CACHE["Cache Layer"]
        RedisPrimary[Redis Primary]
        RedisReplica[Redis Replica]
    end

    subgraph DB["Database Layer"]
        DBPrimary[(PostgreSQL Primary)]
        DBReplica1[(Read Replica 1)]
        DBReplica2[(Read Replica 2)]
    end

    subgraph EXTERNAL["External Services"]
        Sales[Sales API]
        Service[Service API]
    end

    subgraph OBS["Observability"]
        Metrics[Prometheus]
        Dashboard[Grafana]
        Logs[Centralized Logging]
        Tracing[Distributed Tracing]
    end

    Client --- Gateway
    Gateway --- LB

    LB --- Pod1
    LB --- Pod2
    LB --- Pod3

    HPA -.-> Pod1
    HPA -.-> Pod2
    HPA -.-> Pod3

    Pod1 --- RedisPrimary
    Pod2 --- RedisPrimary
    Pod3 --- RedisPrimary

    RedisPrimary --- RedisReplica

    Pod1 --- DBPrimary
    Pod2 --- DBPrimary
    Pod3 --- DBPrimary

    DBPrimary --- DBReplica1
    DBPrimary --- DBReplica2

    Pod1 --- Sales
    Pod1 --- Service

    Pod1 --- Metrics
    Pod1 --- Logs
    Pod1 --- Tracing

    Metrics --- Dashboard
```

### Suggested deployment topology

| Component | Initial deployment |
|---|---:|
| API Gateway | 2 replicas |
| Spring Boot | 3 Pods, autoscale up to 10 |
| Redis | 1 Primary + 1 Replica |
| PostgreSQL | 1 Primary + 2 Read Replicas |
| Prometheus | 1 instance |
| Grafana | 1 instance |
| Logging / Tracing Collectors | 2 instances |

*Replica counts are illustrative architecture assumptions, not capacity-tested values.*

## 5. Application layer

`search(Vin)` does four things, in this order:

1. Submit `SalesDocumentPort.findByVin` and `ServiceDocumentPort.findByVin` to the executor.
2. Wait with `CompletableFuture.allOf(...).get(deadline)`.
3. Build one `DocumentSearchResult`. The domain derives the aggregation status.
4. Save one `SearchHistory` through `SearchHistoryRepository`.

The service is a plain class. Spring constructs it in `SearchDocumentsConfiguration` and passes the ports, a clock, the deadline, and the executor wrapped by `MdcPropagatingExecutor`. The wrapper copies the MDC map captured at submission onto the worker and restores the worker's previous map afterwards.

Each adapter sets `DocumentSource` itself. A source field inside the external JSON cannot override that label.

## 6. Concurrency

`documentSearchExecutor` is a `ThreadPoolExecutor`:

| Setting | Value in code |
| --- | --- |
| Core and maximum threads | 2 |
| Queue | `ArrayBlockingQueue` of 8 |
| Rejection policy | `AbortPolicy` |
| Thread names | `document-search-N`, daemon |
| Shutdown | Bean `destroyMethod = shutdown` |

Each search submits two tasks. About five searches can be accepted together before the pool rejects another submission. This bound is the assessment configuration. It is not a claim that one process can serve a large concurrent population.

`supplyAsync` uses that executor directly. A rejected submission throws `RejectedExecutionException` on the request thread. `SearchDocumentsService` maps that to `SearchOverloadedException` and does not call `save`. The API returns HTTP 503 with the fixed detail `The search could not be accepted.` That status means this process's executor is exhausted. The body does not name the pool, the queue, or the exception class. This is not HTTP 429 and not a per-caller limit. Unexpected exceptions stay HTTP 500. If the first submission is accepted and the second is rejected, the first task may still run, and its result is discarded.

The servlet thread stays on `get` until both futures complete or the deadline fires. Completing a future at the deadline does not cancel the HTTP call. `CompletableFuture.complete` also does not replace a result that is already set, so a source that finished keeps its status.

## 7. Timeouts and failure

Three different limits apply. They are not one timeout counted twice.

| Limit | Value | Where it is enforced |
| --- | --- | --- |
| Connect timeout | 1 second | JDK `HttpClient` via `docviewer.external.connect-timeout` |
| Read timeout | 1.5 seconds | `docviewer.external.response-timeout=1500ms` |
| Aggregation deadline | 3 seconds | `SearchDocumentsService.AGGREGATION_DEADLINE` |

The calls overlap, so the wait is the slower call, capped by the deadline. One call's connect plus read is 2.5 seconds, inside the 3 second wait. The HTTP timeouts are what release a blocked worker. The deadline is the backstop when a task has not finished, including when it is still queued.

`ExternalSourceCall` classifies the outcome:

| Condition | Source status | Log category |
| --- | --- | --- |
| HTTP timeout (`HttpTimeoutException` or `SocketTimeoutException`) | `TIMED_OUT` | `timeout` |
| Other connection failure | `FAILED` | `unreachable` |
| Non-success HTTP status, including 404 | `FAILED` | `http_status` |
| Unreadable body, null list, more than 100 documents, missing required field | `FAILED` | `invalid_payload` or `unreadable_body` |

`TIMED_OUT` is not stored as `FAILED`. Both count as unsuccessful when `aggregationStatus()` is derived. There is no retry.

A history row is written for every accepted search, including `FAILED` and `TIMED_OUT`, and then the controller chooses 200 or 502.

Expected source failures are logged as one warning line with the category, the HTTP status when present, and the request id. That line does not include the response body or the upstream URL. Unexpected exceptions are logged with the throwable. HTTP 500 uses the fixed detail `The search could not be completed.`

### Why retry and a circuit breaker are absent

Both would change behavior that this version keeps explicit. A retry would send another call to a source that has already failed or timed out, inside a deadline that is only 3 seconds. A circuit breaker would hide later calls after a threshold that this process does not measure. The current controls are the bounded pool, the two HTTP timeouts, the aggregation deadline, and partial success. Adding a breaker or a retry is a later decision, after failure rates are measured. Neither is in `pom.xml` or in the service.

## 8. Persistence

One table, `search_history`, created by Flyway `V1__create_search_history.sql`. There is no JPA and no second migration.

| Column | Rule |
| --- | --- |
| `id` | Identity. `SearchHistory` has no id. |
| `vin` | `char(17)`, check `^[A-HJ-NPR-Z0-9]{17}$` |
| `searched_at` | `timestamptz`, written in UTC |
| `sales_status`, `service_status` | `SUCCESS`, `FAILED`, or `TIMED_OUT` |
| `document_count` | Zero or greater, and zero unless a source succeeded |

VIN is not unique. The same vehicle can be searched again. The index is `(vin, searched_at desc)`. The repository has no query method, and the API does not read the table. The index is there for a future lookup. It is unused by the current request path.

The database does not store document bodies. Documents remain in Sales and Service.

`spring.datasource.hikari.*` is not set. The connection pool is the framework default. This document does not claim a pool size that the properties file does not contain.

## 9. Observability

Implemented:

- `X-Request-ID`, validated as 1 to 64 characters from `A-Z`, `a-z`, `0-9`, `_`, and `-`. Any other value, including a control character, becomes a UUID. The same value is written on the response.
- MDC key `requestId`, copied onto pool workers and removed after the request.
- One info line after a successful insert: aggregation status, both source statuses, document count, `durationMs`, and `requestId`.
- Warning lines for expected source failures.
- `/actuator/health/liveness` includes `livenessState` only.
- `/actuator/health/readiness` includes `readinessState` and `db`.
- `management.endpoints.web.exposure.include=health`. `/actuator/env` is not exposed.

Liveness does not check PostgreSQL, Sales, or Service. Readiness does check the database. A Sales or Service failure leaves both probes up, so one external outage does not remove the process from traffic while the other source can still answer.

Not implemented, and not described here as present:

- A JSON log encoder or a Logback pattern that prints MDC as its own field. The request id is inside the message text. Logs go to the process console. No log file is configured.
- Custom counters or timers.
- A tracing library, span, or trace id. The request id is correlation inside this process only. It is not propagated to Sales or Service.
- Prometheus or Grafana.

## 10. Security

The boundary this process enforces is input shape, response disclosure, and resource caps. Caller identity is outside the process. Details and severities are in [security-review.md](security-review.md).

### Authentication and authorization

Requirements assumption A-2: this assessment has no authentication and no per-user authorization. There is no Spring Security dependency, no API key, and no user or dealer type. Any client that can open port 8080 can search any valid VIN. The response is document metadata, not file content.

That is acceptable only for the assessment and a trusted network. It is not an access-control design. In a later deployment, TLS and authentication belong at a gateway, or this process becomes an OAuth2 resource server with the issuer and audience supplied as configuration. Authorization would then decide whether that caller may search the VIN, before `search` runs. HTTP 400 for a malformed VIN stays as it is. A VIN the caller may not see would be HTTP 403 and would not call Sales, Service, or the history insert. None of that is implemented.

### Input validation

| Input | Rule in code |
| --- | --- |
| VIN | Trim, `Locale.ROOT` uppercase, then `^[A-HJ-NPR-Z0-9]{17}$`. Failure is HTTP 400 with a fixed detail. The use case is not called and no history row is written. |
| `X-Request-ID` | 1–64 characters from `A-Za-z0-9_-` after trim. A control character, including CR or LF, replaces the whole value with a UUID before it is written on the response or into MDC. |
| Sales and Service JSON | At most 100 documents, checked after Jackson has built the list. Each of `id`, `name`, `type`, and `reference` must be non-blank, at most 500 characters, and free of ISO control characters. A violation fails that source. Neither the client message nor the domain exception message contains the rejected text. Validation runs before aggregation. History stores statuses and a count, not document text. |
| History insert | Named JDBC parameters. The VIN is the validated value. |

There is no query string and no request body on the search endpoint. The request-header limit is set to 8KB.

`JdkClientHttpRequest` reads the upstream body with `HttpResponse.BodyHandlers.ofInputStream()`. Jackson then builds the whole response object. The 100-document check and the 500-character check run after that object exists. This application does not set a Jackson string limit, so the library default of 20,000,000 characters still applies during parsing. A huge array can be allocated before the 100-document check rejects it. Replacing the client with a streaming parser is not part of this assessment. The read timeout remains 1.5 seconds.

### Rate limiting

This process does not return HTTP 429 and does not keep a request counter. The 2-thread pool with a queue of 8 is a concurrency bound. When it rejects work, the client receives HTTP 503 and no history row is written. A shared request limit needs a caller identity and a place in front of every replica. That is a gateway concern. Adding a process-local map, or Redis only for this assessment, would not be a distributed limit.

### Secrets

`docviewer` / `docviewer` in `application.properties` and `compose.yaml` are the local Compose defaults. Tests use `test` / `test`. Neither pair is a production credential. Deployment should inject `DOCVIEWER_DB_URL`, `DOCVIEWER_DB_USERNAME`, and `DOCVIEWER_DB_PASSWORD` from the environment or a secrets manager. Sales and Service are called with no credential. Expected failure logs omit upstream bodies and URLs. HTTP 500 uses the fixed detail `The search could not be completed.` `server.error.include-message`, `include-binding-errors`, and `include-stacktrace` are `never`.

### CORS and headers

No browser origin is configured, and CORS is not enabled. There is no `Access-Control-Allow-Origin` header.

`ApiSecurityHeadersFilter` sets `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`, `X-Frame-Options: DENY`, and `Referrer-Policy: no-referrer`. HSTS is not set, because this process serves plain HTTP and the header belongs on the TLS terminator. Content-Security-Policy is not set, because Swagger UI is served from this process and a strict policy would block it.

### Actuator

Only `health` is exposed. Liveness does not include the database or the external APIs. Readiness includes the database. `show-details` and `show-components` are `never`. `env` and `configprops` keep `show-values=never` even though those endpoints are not exposed. `/actuator/heapdump` and `/actuator/threaddump` are not exposed.

### What is not a security control here

Swagger UI remains enabled for the local demo. Compose publishes PostgreSQL and the WireMock admin ports for the same demo. Neither is a production edge.

## 11. Technology choices

| Choice | Why this codebase uses it | Trade-off |
| --- | --- | --- |
| Spring MVC and `RestClient` | The operation is a bounded synchronous wait | The servlet thread blocks until the futures finish |
| `CompletableFuture` on one pool | Two independent calls overlap without a second programming model | The pool must be bounded, and MDC must be copied by hand |
| JDBC `JdbcClient` | One insert and no reload | No object mapper and no query API |
| PostgreSQL and Flyway | The assessment requires a relational store and a repeatable schema | Readiness depends on that database |
| Partial success | One dead system still returns the other system's documents | Clients must read the source statuses |
| No retry and no breaker | Avoid extra load without a measured failure rate | A caller can hit a failing source on every search until the timeout |
| No cache | Sales and Service own the documents, and no freshness rule is defined | A repeated VIN calls both systems again |

WebFlux, Redis, and Kafka are not used. The `pom.xml` dependencies are Web, Actuator, Springdoc, JDBC, Flyway, and the PostgreSQL driver. Test scope adds JUnit, WireMock, and Testcontainers.

## 12. Scale, stated separately from the current process

The process is stateless apart from the history insert, so more than one copy can sit behind a load balancer later. That deployment is not in this repository. Compose starts one PostgreSQL and two WireMock containers. It does not start the application, and it does not start a second application replica.

What would have to be measured before any scale claim:

- Searches per second and how often the same VIN repeats
- Upstream latency against the 1 second and 1.5 second limits
- How often the pool rejects work
- Insert rate on `search_history`

Until those numbers exist, the honest capacity statement is the table in section 6: 2 threads and a queue of 8. Horizontal copies, a gateway, read replicas, partitioning, and a cache are possible later. They are not components of this build. A cache, if one is ever added, would have to keep a per-source success for a defined time and would still have to record each search if the history rule stays as it is. Failed and timed-out sources would still need a later call.

## 13. GenAI in the design

An AI assistant was used to compare options, sketch the ports, and draft tests and these documents. The source in this repository is the record of what was kept.

The assistant proposed, and the tree does not contain, a reactive stack, a document snapshot table, retries, a circuit breaker, and a metrics or tracing stack. Those proposals were dropped because the assessment's synchronous search does not require them and because the code would then document features it does not run.

Verification that does exist is automated: VIN rules, partial and total failure, timeout classification, adapter mapping, the history insert and its checks, the HTTP status mapping, correlation and MDC, and the health probes. `mvn test` runs that suite. Docker must be available because the Spring tests start PostgreSQL with Testcontainers.

## 14. Decisions that are easy to misread

| Statement | What the code does |
| --- | --- |
| The calls are parallel, so the budget is the sum of both timeouts | The wait is the slower call, bounded by 3 seconds |
| The aggregation deadline cancels HTTP | It completes the future only. The read timeout ends the socket |
| A timeout is a `FAILED` status | The status is `TIMED_OUT`. Aggregation still treats it as unsuccessful |
| History is written inside the HTTP transaction | The HTTP calls finish first. The insert has its own transaction |
| The pool is ready for a large user population | 2 threads and a queue of 8 reject further work |
| The pool is a rate limit | Rejection is HTTP 503. There is no HTTP 429 |
| Logs, metrics, and traces are all present | Request-id log lines and health probes are present. Metrics and traces are not |
