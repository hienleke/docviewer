# Application layer

`SearchDocumentsUseCase` is the search orchestration. This layer does not call HTTP, open a database connection, or expose a REST endpoint. Adapters and `JdbcSearchHistoryRepository` implement the outbound ports. `DocumentSearchController` calls the inbound port.

The running application is Spring MVC. The engineering rule forbids reactive stacks unless a requirement demands them, and the project has no WebFlux dependency. Aggregation therefore uses `CompletableFuture` on one supplied executor. There is no `Mono`, `block()`, or `subscribe()`.

## 1. Use case responsibilities

`SearchDocumentsUseCase` is the inbound port. It has one method, `search(Vin)`.

The VIN is already a validated value object. The port does not accept a raw string, so a malformed VIN cannot reach either external system. The method returns one `DocumentSearchResult`.

## 2. Application service responsibilities

`SearchDocumentsService` implements that port. It is a plain class. Spring constructs it in `SearchDocumentsConfiguration.searchDocumentsService` and passes `SalesDocumentPort`, `ServiceDocumentPort`, `SearchHistoryRepository`, a `Clock` from `Clock.systemUTC()`, and `SearchDocumentsService.AGGREGATION_DEADLINE`. The executor argument is `documentSearchExecutor` wrapped by `MdcPropagatingExecutor`. The pool bean is a `ThreadPoolExecutor` with 2 threads, a queue of 8, and `AbortPolicy`.

The service does four things when both submissions are accepted:

1. Submit the Sales call and the Service call to the executor.
2. Wait until both finish, or until the aggregation deadline.
3. Build one `DocumentSearchResult`. The domain derives `AggregationStatus` from the two source outcomes.
4. Save one `SearchHistory` row through `SearchHistoryRepository`.

Each document is labeled with the port that returned it. A source field inside an adapter payload cannot override that label.

If the executor rejects a submission, the service throws `SearchOverloadedException` and does not call `save`. The API maps that exception to HTTP 503. That status is capacity exhaustion of this process's pool. It is not HTTP 429, and this layer does not count requests per caller. If the first submission is accepted and the second is rejected, the first task may still run and its result is discarded.

## 3. Aggregation flow

```mermaid
sequenceDiagram
    participant Client
    participant Service as SearchDocumentsService
    participant Sales as SalesDocumentPort
    participant ServiceApi as ServiceDocumentPort
    participant History as SearchHistoryRepository

    Client->>Service: search(vin)
    par
        Service->>Sales: findByVin(vin)
        Service->>ServiceApi: findByVin(vin)
    end
    Service->>Service: SourceResult per source
    Service->>Service: DocumentSearchResult
    Service->>History: save(SearchHistory)
    Service-->>Client: DocumentSearchResult
```

Sales documents stay ahead of Service documents. Order inside each source stays as that port returned it. A failed or timed-out source contributes no documents, because `SourceResult` rejects documents on those statuses.

## 4. Failure handling

| Sales | Service | Aggregation |
| --- | --- | --- |
| OK, with or without documents | OK, with or without documents | `SUCCESS` |
| OK | `FAILED` or `TIMED_OUT` | `PARTIAL_SUCCESS` |
| `FAILED` or `TIMED_OUT` | OK | `PARTIAL_SUCCESS` |
| `FAILED` or `TIMED_OUT` | `FAILED` or `TIMED_OUT` | `FAILED` |

`SourceTimeoutException` becomes `TIMED_OUT`. `SourceFailureException` becomes `FAILED`. Any other runtime exception, and a `null` list, become `FAILED`. None of those become `OK` with an empty list.

A finished source is left as it completed when the other source misses the deadline. The search does not retry a failed call. If saving history throws, that exception propagates and the search is not reported as saved.

## 5. Concurrency strategy

Both ports are submitted before the service waits. The wait is `CompletableFuture.allOf(...).get(deadline)`.

`SearchDocumentsService.AGGREGATION_DEADLINE` is 3 seconds. That is the wait for both tasks, not the HTTP read timeout. Each external call uses `docviewer.external.connect-timeout` of 1 second and `docviewer.external.response-timeout` of 1500ms. Those two limits are properties. The 3 second deadline is a constant on the service. The calls overlap, so the search waits for the slower call, inside the 3 second deadline. Tests may pass a shorter deadline.

When the deadline fires, a source that has not finished is completed as `TIMED_OUT`. A source that has already finished keeps its result. Completing the future does not cancel the HTTP call. `ExternalApiConfiguration` applies the connect and read timeouts on the JDK client, and those timeouts are what release the worker.

The executor is injected. This class does not create an unbounded pool.

## 6. Design decisions

- The project stays on Spring MVC and `CompletableFuture`. WebFlux would add a second programming model the assessment and the engineering rule do not require.
- `SearchDocumentsUseCase` lives in `application.port.in`. `SearchDocumentsService` lives in `application.service` and is its only implementation. `DocumentSearchController` depends on the inbound port.
- Outbound ports live in `application.port.out`. Domain models live in `domain.model`. `InvalidVinException`, `SourceFailureException`, and `SourceTimeoutException` live in `domain.exception`. `SearchHistory` stays in the domain because it is the search record, not a database row.
- A successful source call is `SourceStatus.SUCCESS`, including an empty document list. `AggregationStatus.SUCCESS` means both sources returned `SUCCESS`. The search time is stored on `DocumentSearchResult` and copied into `SearchHistory`.
- History uses `SearchHistoryRepository.save`. `JdbcSearchHistoryRepository` is the implementation. It is a Spring `@Component`, and `save` is `@Transactional`. The insert uses `JdbcClient` named parameters into `search_history`: VIN, search time, both source statuses, and the document count. Flyway migration `V1__create_search_history.sql` creates the table. The insert runs only after both source calls have produced a `SourceResult`. Document text is not stored.
