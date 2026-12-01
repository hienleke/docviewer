# Application layer

Phase 3 adds the search orchestration behind `SearchDocumentsUseCase`. It does not call HTTP, open a database connection, or expose a REST endpoint.

The running application is Spring MVC. The engineering rule forbids reactive stacks unless a requirement demands them, and the project has no WebFlux dependency. Aggregation therefore uses `CompletableFuture` on one supplied executor. There is no `Mono`, `block()`, or `subscribe()`.

## 1. Use case responsibilities

`SearchDocumentsUseCase` is the inbound port. It has one method, `search(Vin)`.

The VIN is already a validated value object. The port does not accept a raw string, so a malformed VIN cannot reach either external system. The method returns one `DocumentSearchResult`.

## 2. Application service responsibilities

`SearchDocumentsService` implements that port. It is a plain class, constructed with the two document ports, the history port, an executor, a clock, and the aggregation deadline. Spring does not create it yet, because the outbound adapters do not exist.

The service does four things:

1. Submit the Sales call and the Service call to the executor.
2. Wait until both finish, or until the aggregation deadline.
3. Build one `DocumentSearchResult`. The domain derives `AggregationStatus` from the two source outcomes.
4. Save one `SearchHistory` row through `SearchHistoryRepository`.

Each document is labeled with the port that returned it. A source field inside a future adapter payload cannot override that label.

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

The deadline is 3 seconds: the approved per-call budget of 1 second to connect plus 2 seconds to respond. The calls overlap, so the search waits for one budget, not two. `SearchDocumentsService.AGGREGATION_DEADLINE` holds that value. Tests pass a shorter duration.

When the deadline fires, a source that has not finished is completed as `TIMED_OUT`. A source that has already finished keeps its result. The pool thread for a slow call can still be busy until that call returns. The adapter's own timeout, added in a later phase, is what releases it. This phase does not cancel work that already succeeded.

The executor is injected. This class does not create an unbounded pool.

## 6. Design decisions

- The project stays on Spring MVC and `CompletableFuture`. WebFlux would add a second programming model the assessment and the engineering rule do not require.
- `SearchDocumentsUseCase` lives in `application.port.in`. `SearchDocumentsService` lives in `application.service` and is its only implementation. Controllers, added later, depend on the inbound port.
- Outbound ports live in `application.port.out`. Domain models live in `domain.model`. `InvalidVinException`, `SourceFailureException`, and `SourceTimeoutException` live in `domain.exception`. `SearchHistory` stays in the domain because it is the search record, not a database row.
- A successful source call is `SourceStatus.SUCCESS`, including an empty document list. `AggregationStatus.SUCCESS` means both sources returned `SUCCESS`. The search time is stored on `DocumentSearchResult` and copied into `SearchHistory`.
- History uses the existing `save(SearchHistory)` contract. There is no repository implementation and no SQL in this phase.
- The sources for the approved domain and ports were missing from the tree. They were restored to the compiled contracts. `DocumentSearchResult` gained `aggregationStatus()` so partial success is distinct from full success. Its constructor and components are unchanged.
