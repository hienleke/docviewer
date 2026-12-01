# System Design Document
## Unified Vehicle Document Viewer

**Project:** Keyloop Technical Assessment – Scenario D  
**Implementation:** Backend  
**Language:** Java 21  
**Framework:** Spring Boot  
**Architecture Style:** Hexagonal Architecture  
**Status:** Current implementation with future scalability considerations

---

# 1. Overview

## 1.1 Purpose

The Unified Vehicle Document Viewer provides a single REST API for retrieving vehicle-related documents from two independent external systems:

- **Sales System:** Provides vehicle sales documents.
- **Service System:** Provides vehicle repair orders and service documents.

Instead of requiring clients to integrate with multiple systems, the application aggregates the results and exposes a unified API.

The system is designed with a focus on:

- Maintainability and separation of concerns.
- Resilience against external dependency failures.
- Concurrent integration with independent external systems.
- Reliable search history persistence.
- Observability and operational diagnostics.
- A foundation for future horizontal scaling.

## 1.2 Scope

The current implementation includes:

- REST API for vehicle document searches.
- VIN validation and normalization.
- Concurrent Sales and Service API calls.
- Document aggregation.
- Partial success and complete failure handling.
- Search history persistence in PostgreSQL.
- External API integration using Spring RestClient.
- Bounded concurrency and timeout controls.
- Request correlation and structured logging.
- Health checks through Spring Boot Actuator.

The current implementation is an assessment-scale solution. It is not yet configured or load-tested for one million users.

---

# 2. Functional Architecture

## 2.1 High-Level Architecture

```mermaid
flowchart TB
    Client[API Client / Swagger / cURL]

    subgraph Application["Unified Document Viewer"]
        API[REST API Controller]
        Validation[VIN Validation]
        UseCase[Search Documents Use Case]
        Aggregation[Document Aggregation Service]
        Executor[Bounded Thread Pool]
        History[Search History Repository]
        ErrorHandling[Exception Handling]
    end

    Sales[External Sales API]
    Service[External Service API]
    DB[(PostgreSQL)]

    Client --> API
    API --> Validation
    Validation --> UseCase
    UseCase --> Aggregation

    Aggregation --> Executor
    Executor --> Sales
    Executor --> Service

    Aggregation --> History
    History --> DB

    API --> ErrorHandling
    ErrorHandling --> Client
    Aggregation --> API
```

## 2.2 Architectural Style

The application follows Hexagonal Architecture (Ports and Adapters).

The objective is to keep business logic independent of infrastructure and external technologies.

### Domain Layer

Responsible for core business concepts and rules.

Examples:

- Vehicle VIN.
- Document.
- Source status.
- Aggregation result.
- Business exceptions.

The domain layer does not depend on Spring, PostgreSQL, or external HTTP clients.

### Application Layer

Coordinates business use cases.

Main responsibilities:

- Execute document searches.
- Coordinate Sales and Service integrations.
- Aggregate results.
- Determine the overall search outcome.
- Persist search history through an application port.

The application layer depends on abstractions rather than infrastructure implementations.

### Infrastructure Layer

Provides technical implementations of application ports.

Examples:

- Sales API adapter.
- Service API adapter.
- PostgreSQL search history repository.
- HTTP client configuration.
- Executor configuration.
- Request correlation and observability components.

### API Layer

Exposes the application through REST endpoints.

Responsibilities:

- Request mapping.
- Input validation.
- HTTP response mapping.
- API-level exception handling.

---

# 3. Technology Choices

| Technology | Purpose | Rationale |
|---|---|---|
| Java 21 | Programming language | Mature ecosystem and modern language features |
| Spring Boot | Application framework | Production-oriented application infrastructure |
| Spring MVC | REST API | Straightforward synchronous HTTP request handling |
| RestClient | External HTTP integration | Suitable for synchronous HTTP calls |
| CompletableFuture | Concurrent execution | Allows independent external calls to execute concurrently |
| PostgreSQL | Search history persistence | Reliable relational persistence |
| JDBC | Database access | Explicit SQL and lightweight persistence |
| Flyway | Database migrations | Version-controlled schema changes |
| WireMock | External API simulation | Repeatable integration and failure testing |
| Springdoc OpenAPI | API documentation | Interactive API exploration |
| Spring Boot Actuator | Health endpoints | Application liveness and readiness checks |

The technology choices are intentionally pragmatic. Reactive infrastructure, distributed messaging, and additional persistence systems are not introduced without a demonstrated requirement.

---

# 4. Request and Data Flow

## 4.1 Document Search Flow

```mermaid
sequenceDiagram
    autonumber
    participant Client
    participant API as REST Controller
    participant App as SearchDocumentsUseCase
    participant Service as Aggregation Service
    participant Sales as Sales API
    participant Repair as Service API
    participant DB as PostgreSQL

    Client->>API: GET /api/v1/vehicles/{vin}/documents
    API->>API: Validate and normalize VIN

    alt Invalid VIN
        API-->>Client: 400 Bad Request
    else Valid VIN
        API->>App: Search documents
        App->>Service: Execute aggregation

        par Concurrent external calls
            Service->>Sales: GET /vehicles/{vin}/documents
            Sales-->>Service: Sales documents / failure
        and
            Service->>Repair: GET /vehicles/{vin}/repair-orders
            Repair-->>Service: Service documents / failure
        end

        Service->>DB: Persist search history
        DB-->>Service: Persistence result

        Service-->>API: Aggregated search result
        API-->>Client: HTTP response
    end
```

## 4.2 Aggregation Outcomes

The application supports three aggregation outcomes:

| Outcome | Sales | Service | HTTP response |
|---|---|---|---|
| SUCCESS | Success | Success | 200 |
| PARTIAL_SUCCESS | Success | Failure | 200 |
| PARTIAL_SUCCESS | Failure | Success | 200 |
| FAILED | Failure | Failure | 502 |

The API preserves source attribution so clients can identify which external system supplied each document.

A valid search request is recorded in search history, including searches where external systems fail.

Invalid VIN requests do not invoke external APIs and do not create search history records.

External document contents are not persisted. PostgreSQL stores search history only.

---

# 5. Failure Handling and Resilience Strategy

## 5.1 Failure Handling Principles

The Sales and Service systems are independent dependencies.

A failure in one source should not automatically prevent the application from returning documents from the other source.

The application therefore uses:

- Concurrent execution.
- Bounded thread pool capacity.
- Connection and read timeouts.
- Aggregation deadline.
- Per-source failure classification.
- Partial success handling.
- Request correlation for troubleshooting.

## 5.2 Current Failure Handling Flow

```mermaid
flowchart TD
    A[Incoming Request] --> B{Valid VIN?}

    B -- No --> C[Return 400 Bad Request]
    B -- Yes --> D[Execute Sales and Service Calls Concurrently]

    D --> E[Sales Result]
    D --> F[Service Result]

    E --> G{Sales Successful?}
    F --> H{Service Successful?}

    G --> I[Evaluate Aggregation]
    H --> I

    I --> J{Number of Successful Sources}

    J -- Both --> K[SUCCESS]
    J -- One --> L[PARTIAL_SUCCESS]
    J -- None --> M[FAILED]

    K --> N[Persist Search History]
    L --> N
    M --> N

    N --> O{Persistence Successful?}

    O -- No --> P[Unexpected Error / HTTP 500]
    O -- Yes --> Q{Aggregation Outcome}

    Q -- SUCCESS --> R[HTTP 200]
    Q -- PARTIAL_SUCCESS --> S[HTTP 200 with Partial Results]
    Q -- FAILED --> T[HTTP 502]
```

## 5.3 Timeout Strategy

The current implementation uses bounded timeout controls:

| Configuration | Current value | Purpose |
|---|---:|---|
| Connection timeout | 1 second | Limits time spent establishing an external connection |
| Read timeout | 1.5 seconds | Limits waiting for an external response |
| Aggregation deadline | 3 seconds | Bounds the aggregation operation |
| Executor threads | 2 | Limits concurrent blocking tasks |
| Executor queue capacity | 8 | Bounds pending tasks |
| Rejection policy | AbortPolicy | Rejects submissions when executor capacity is exhausted |

The aggregation deadline and socket timeouts serve different purposes.

The aggregation deadline bounds how long the application waits for the combined operation. It does not guarantee that an already-running blocking HTTP request is cancelled.

The HTTP connection and read timeouts provide the underlying bounds on blocking network operations.

## 5.4 Failure Scenarios

| Scenario | Current behavior |
|---|---|
| Invalid VIN | Return HTTP 400 without external calls |
| Sales API unavailable | Continue with Service result |
| Service API unavailable | Continue with Sales result |
| Both external APIs unavailable | Return HTTP 502 |
| External API timeout | Treat the affected source as failed |
| Executor capacity exhausted | Reject task submission; handle as a source/application failure according to the aggregation path |
| PostgreSQL unavailable during history persistence | Request fails with an unexpected server error |
| Unexpected application exception | Return HTTP 500 |

## 5.5 Circuit Breaker and Retry Decisions

Circuit breakers and automatic retries are not implemented in the current version.

This is an intentional decision rather than an omission.

The current implementation already has bounded execution and timeout controls. There is not yet sufficient production telemetry to establish whether retries or circuit breakers would provide measurable benefits.

For a future production deployment:

- Introduce an independent circuit breaker for Sales and Service.
- Avoid allowing failures in one dependency to affect the other.
- Retry only transient failures.
- Use bounded retries with exponential backoff and jitter.
- Do not retry validation errors or ordinary client-side 4xx responses.
- Avoid retrying non-idempotent operations without appropriate safeguards.

A circuit breaker should be based on dependency-level failures, not every unsuccessful business response.

---

# 6. Persistence Design

## 6.1 Search History

PostgreSQL is used to persist search history.

The current design intentionally avoids storing external document contents.

Benefits include:

- Reduced data duplication.
- Smaller database storage requirements.
- Clear separation between document ownership and search history.
- Reduced coupling to external document schemas.

## 6.2 Database Responsibilities

The database is responsible for:

- Persisting valid search attempts.
- Recording the search outcome.
- Supporting search history retrieval if required in future iterations.

The current persistence implementation is synchronous.

If search history becomes a mandatory audit record, persistence failure must remain visible to the caller or be handled through a durable mechanism.

An asynchronous queue should not silently replace mandatory persistence without an explicit reliability guarantee.

---

# 7. Observability Strategy

Observability is necessary to understand application behavior and diagnose failures across external dependencies.

## 7.1 Current Implementation

| Capability | Current status |
|---|---|
| Request correlation ID | Implemented |
| MDC propagation across executor tasks | Implemented |
| Structured completion logs | Implemented |
| Source-level failure logs | Implemented |
| Request duration logging | Implemented |
| Liveness health check | Implemented |
| Readiness health check | Implemented |
| Database readiness check | Implemented |
| Custom business metrics | Not implemented |
| Distributed tracing | Not implemented |
| Prometheus/Grafana integration | Not implemented |

## 7.2 Logging

Each request receives a correlation identifier.

The identifier is returned through the `X-Request-ID` response header and propagated through application execution using MDC.

Completion logs include information such as:

- Request ID.
- Aggregation status.
- Sales source status.
- Service source status.
- Document count.
- Request duration.

Expected external failures are logged without unnecessarily exposing exception details or sensitive response data.

## 7.3 Health Checks

The application exposes separate liveness and readiness checks.

- **Liveness:** Indicates whether the application process is functioning.
- **Readiness:** Indicates whether the application is ready to serve traffic, including database availability.

External Sales and Service availability is intentionally not used as a global readiness condition.

This prevents one unavailable external dependency from automatically removing otherwise functional application instances from service.

## 7.4 Future Observability Improvements

For production operation, consider adding:

- Request rate and error-rate metrics.
- Latency percentiles, especially p95 and p99.
- Per-dependency latency and failure metrics.
- Executor active thread and queue utilization metrics.
- Database connection pool metrics.
- Distributed tracing using OpenTelemetry.
- Prometheus and Grafana dashboards.
- Alerting based on service-level objectives.

---

# 8. Scalability and Evolution Towards 1 Million Users

## 8.1 Scalability Considerations

One million registered users does not necessarily mean one million concurrent requests.

Capacity planning must be based on actual workload characteristics, including:

- Requests per second.
- Concurrent in-flight requests.
- Average and tail latency.
- External API throughput limits.
- Database throughput.
- Traffic distribution and peak load.

Little's Law provides a useful starting point:

\[
L = \lambda \times W
\]

Where:

- \(L\) = average number of requests in flight.
- \(\lambda\) = average request arrival rate.
- \(W\) = average time spent processing a request.

For example, if the application receives 500 requests per second and average request latency is 2 seconds:

\[
L = 500 \times 2 = 1000
\]

The system would need to support approximately 1,000 concurrent in-flight requests on average.

This is an illustrative calculation, not a capacity claim for the current implementation.

## 8.2 Future Scalable Architecture

```mermaid
flowchart TB
    Users[Clients]

    Edge[CDN / WAF]
    Gateway[API Gateway]

    subgraph Application["Horizontally Scaled Application Layer"]
        API1[Application Instance 1]
        API2[Application Instance 2]
        API3[Application Instance N]
    end

    subgraph Resilience["Dependency Protection"]
        RL[Rate Limiting]
        CB[Per-Dependency Circuit Breakers]
        BH[Bulkheads and Concurrency Limits]
    end

    subgraph External["External Systems"]
        Sales[Sales API]
        Service[Service API]
    end

    subgraph Data["Persistence Layer"]
        DB[(PostgreSQL Primary)]
        Replica[(Read Replicas)]
        Cache[(Optional Distributed Cache)]
    end

    Obs[Centralized Logs / Metrics / Traces]

    Users --> Edge
    Edge --> Gateway
    Gateway --> RL

    RL --> API1
    RL --> API2
    RL --> API3

    API1 --> CB
    API2 --> CB
    API3 --> CB

    CB --> BH
    BH --> Sales
    BH --> Service

    API1 --> DB
    API2 --> DB
    API3 --> DB

    DB --> Replica

    API1 -.-> Cache
    API2 -.-> Cache
    API3 -.-> Cache

    API1 -.-> Obs
    API2 -.-> Obs
    API3 -.-> Obs
```

This is a target architecture for future evolution, not a description of the current implementation.

## 8.3 Scaling Application Instances

The application is designed around stateless request processing, making horizontal scaling a reasonable future direction.

A production deployment could introduce:

- Multiple application replicas.
- Load balancing.
- API gateway.
- Rate limiting.
- Container orchestration.
- Independent resource limits per external dependency.

Each instance would need its own bounded executor and appropriate connection limits.

Adding application replicas alone does not solve external API capacity constraints. Aggregate concurrency across all replicas must remain within the capacity of Sales and Service.

## 8.4 External Dependency Protection

As traffic grows, external services may become the main throughput bottleneck.

Potential improvements:

- Separate concurrency limits for Sales and Service.
- Independent circuit breakers.
- Selective retries with backoff and jitter.
- Rate limiting.
- Bulkheads to isolate dependency failures.
- Carefully defined degradation behavior.

These controls prevent one slow or unavailable dependency from consuming all application resources.

## 8.5 Database Scaling

Potential PostgreSQL improvements include:

1. Review and optimize indexes based on actual search-history queries.
2. Configure and size connection pools.
3. Use connection pooling infrastructure such as PgBouncer if necessary.
4. Introduce read replicas for read-heavy workloads.
5. Consider table partitioning as history volume increases.
6. Evaluate archival and retention policies.
7. Consider sharding only when simpler scaling approaches are insufficient.

Database scaling should follow query and workload measurements rather than assumptions based solely on user count.

## 8.6 Caching

Caching is not currently implemented.

A distributed cache such as Redis could be considered if:

- External document data is expensive to retrieve.
- Data freshness requirements permit caching.
- Cache invalidation rules can be defined.
- Cache keys include the correct vehicle and authorization context.

Caching should not be introduced without understanding document freshness and data ownership.

## 8.7 Asynchronous Processing

The current API performs aggregation and search-history persistence synchronously.

If future requirements allow asynchronous processing, a message broker could be introduced for selected workloads.

However, if search history is a mandatory audit record, asynchronous persistence must use a durable delivery mechanism, such as a transactional outbox, rather than best-effort fire-and-forget messaging.

---

# 9. Reliability and Operational Considerations

The following principles guide future production hardening:

- Keep application instances stateless.
- Bound all concurrency and queues.
- Define explicit timeout budgets.
- Isolate independent external dependencies.
- Avoid unbounded retries.
- Monitor queue saturation and rejection rates.
- Keep liveness independent from temporary dependency outages.
- Keep readiness aligned with the dependencies required to serve traffic.
- Define service-level objectives before capacity optimization.
- Perform load and failure testing before production scaling claims.

The system should evolve based on observed bottlenecks rather than introducing infrastructure prematurely.

---

# 10. GenAI Design Usage

## 10.1 Role of GenAI

GenAI was used as an engineering assistant during design, implementation planning, code review, and test-case exploration.

It supported activities such as:

- Exploring architectural alternatives.
- Reviewing separation of concerns.
- Identifying potential failure scenarios.
- Reviewing timeout and concurrency decisions.
- Suggesting test scenarios.
- Improving technical documentation.

## 10.2 Engineering Responsibility

AI-generated suggestions were treated as proposals rather than authoritative implementation decisions.

The engineering process retained human responsibility for:

- Validating business requirements.
- Reviewing architectural decisions.
- Checking implementation against the assessment.
- Running automated tests.
- Reviewing failure behavior.
- Verifying that documentation reflects actual code.

No AI-generated code or architectural recommendation was considered correct without verification.

## 10.3 Verification Approach

Verification included:

- Unit tests for domain and application behavior.
- Adapter tests for external integrations.
- Integration tests for persistence.
- API tests for HTTP behavior.
- Failure-path tests.
- Actuator health-check tests.

The final test report should be updated whenever the implementation changes.

---

# 11. Design Decisions and Trade-offs

| Decision | Reason | Trade-off |
|---|---|---|
| Hexagonal Architecture | Isolate business logic from infrastructure | More interfaces and initial structure |
| Spring MVC | Appropriate for synchronous REST API | Blocking request execution |
| RestClient | Simple synchronous external integration | Requires bounded blocking resources |
| CompletableFuture | Parallelize independent external calls | Requires executor lifecycle and context propagation |
| Bounded ThreadPoolExecutor | Protect application resources | Requests may be rejected under saturation |
| PostgreSQL | Reliable search history persistence | Database availability affects successful request completion |
| Partial success | Preserve useful results during dependency failure | Clients must understand source-level status |
| No circuit breaker initially | Avoid unnecessary complexity without operational evidence | Repeated failures may still generate calls until timeout controls take effect |
| No automatic retry initially | Avoid latency amplification and duplicate work | Transient failures are not automatically retried |
| No cache initially | Avoid unclear freshness and invalidation rules | Repeated searches call external systems again |

---

# 12. Future Evolution Roadmap

| Stage | Focus | Potential improvements |
|---|---|---|
| Current | Assessment implementation | REST API, aggregation, persistence, timeout controls, basic observability |
| Stage 1 | Production visibility | Metrics, tracing, dashboards, alerts |
| Stage 2 | Resilience | Independent circuit breakers, bulkheads, selective retries |
| Stage 3 | Horizontal scaling | Multiple application instances, gateway, load balancing |
| Stage 4 | Data scaling | Index optimization, connection pool tuning, read replicas |
| Stage 5 | Workload optimization | Caching or asynchronous processing where justified |
| Stage 6 | Large-scale validation | Load testing, capacity planning, SLO validation, failure testing |

These stages are possible evolution paths, not commitments to introduce every technology.

---

# 13. Conclusion

The Unified Vehicle Document Viewer demonstrates a modular backend architecture for aggregating documents from independent external systems.

The current implementation prioritizes clear business boundaries, concurrent integration, bounded resource usage, predictable failure handling, persistent search history, and basic operational visibility.

The architecture provides a foundation for future horizontal scaling. However, supporting one million users or a specific concurrent workload would require workload-based capacity planning, production observability, dependency protection, infrastructure sizing, and load testing.

The design deliberately separates implemented capabilities from future architectural options to avoid claiming production readiness without supporting evidence.