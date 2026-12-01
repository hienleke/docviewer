# Phase 4.4 – Document Aggregation Final Review

Read-only review of `SearchDocumentsService` and `SearchDocumentsServiceTest`. No production code, test, or dependency was changed. Maven was not run for this review.

A Surefire report already on disk, from the 2026-11-30 16:13 JDK 21 run, records `SearchDocumentsServiceTest`: 13 tests, 0 failures, 0 errors, 0 skipped, 2.194 seconds. That report is evidence from an earlier run. It is not a new execution.

## Executive summary

The aggregation behavior matches the approved rules. Both ports are submitted before the wait. One shared deadline covers both calls. A finished source is kept when the other misses that deadline. An empty list is success. A null list or an unexpected runtime exception fails only that source. Sales documents stay ahead of Service documents, and the service stamps the source. History is written after both calls finish, and a save failure propagates.

The aggregator does not cancel a call that is still running after the deadline. A blocked port call keeps its pool thread until that call returns. Current Sales and Service adapters limit that wait with a 1-second connect timeout and a 2-second response timeout. The service itself does not create or bound the pool.

Recommendation: **PASS WITH MINOR ISSUES**.

## Verified implementation behavior

| Check | Result |
| --- | --- |
| Both sources run concurrently | Both `supplyAsync` calls are submitted before `allOf().get`. |
| One shared deadline | One `get(aggregationDeadline)` waits for both futures. `AGGREGATION_DEADLINE` is 3 seconds. There is no second per-source wait in this class. |
| A finished source is kept | On `TimeoutException`, `complete(TIMED_OUT)` does not replace a future that has already completed. |
| Empty list is success | A non-null empty list becomes `SourceStatus.SUCCESS`. |
| Null and unexpected exceptions | A null list and any other `RuntimeException` become `FAILED` for that source only. `SourceTimeoutException` stays `TIMED_OUT`. `SourceFailureException` stays `FAILED`. |
| Source and order | `withSource` stamps the port that returned the document. `documents()` is sales, then service. Order inside each list is unchanged. |
| Executor lifecycle | The executor is a constructor argument. This class does not create it and does not shut it down. |
| History | `SearchHistory.from(result)` is saved after the wait, including when both sources failed or timed out. An exception from `save` is not caught. |
| Boundaries | `application` and `domain` do not import `infrastructure`. |

## Findings

### Critical

None.

### Major

None.

### Minor

1. **A timed-out call is not interrupted.** `await` records `TIMED_OUT` and returns. The pool thread stays inside `findByVin` until the port returns. `docs/application-layer.md` already states this. The Phase 3 adapters release that thread through their own timeouts, so the wait is not open-ended for those two clients. A port that blocks without a timeout can still hold a worker. This class does not own a bounded pool, so the production pool still has to be supplied and bounded when the service is wired.

2. **The 3-second constant is not what the tests wait on.** Tests pass 1 second, 3 seconds, or 5 seconds into the constructor. Nothing asserts that `AGGREGATION_DEADLINE` is the value a running application will use. No Spring bean passes that constant today.

### Informational

- `callsBothPortsConcurrently` fails unless both ports have entered `findByVin` before either is released. The test pool has two threads. A single-thread or same-thread implementation would leave the latch at one and fail the two-second wait. `overallDeadlineTimesOutSourcesThatHaveNotFinished` also requires both tasks to have started, and its four-second test timeout would fail if the service blocked on the 30-second sleeps.
- `deadlineDoesNotDiscardASourceThatAlreadySucceeded` depends on the sales call finishing inside the one-second deadline. The stub returns immediately, so that race is small.
- The merged-success test checks document ids and history. It does not check `Document.source` on every row. `serviceSuccessAndSalesFailureIsPartial` does check the remaining document's source. `withSource` runs for every document before `SourceResult.success`, and `SourceResult` rejects a document whose source does not match.
- A null VIN throws `NullPointerException` before either port is called. There is no test for that. An invalid VIN cannot reach this method because `Vin` is already validated.
- `Error` thrown by a port is not caught by `call`. `allOf().get` then throws `ExecutionException`, and the search fails as `IllegalStateException` instead of a one-source `FAILED`. That is outside the runtime-exception rule already implemented.
- The test pool is shut down with `shutdownNow()` after each test. The service correctly leaves that lifecycle to the owner of the executor.

## Concurrency and timeout assessment

The wait is one shared budget. The calls overlap, so a search does not add a second 3-second timeout after the first call finishes.

On deadline expiry, an unfinished future becomes `TIMED_OUT` and an already completed future keeps its `SourceResult`. Later completion of the slow call cannot replace that recorded timeout, because `CompletableFuture.complete` does not overwrite a finished future.

The thread occupied by the slow call is a separate question from the recorded result. This service does not cancel the future. Indefinite exhaustion is avoided for the current adapters only because each `RestClient` has a connect timeout and a response timeout. Concurrent searches still need a bounded executor large enough for two in-flight calls per search.

## Unit test coverage assessment

The 13 tests cover the business matrix that belongs in this phase:

| Test | Scenario |
| --- | --- |
| `bothSourcesSucceedAndHistoryRecordsTheMergedCount` | Both succeed, sales order then service, history count 3, searched time copied |
| `emptyResultsStaySuccessful` | Two empty lists stay `SUCCESS` |
| `salesSuccessAndServiceFailureIsPartial` | Service `FAILED`, sales documents kept |
| `serviceSuccessAndSalesFailureIsPartial` | Sales `FAILED`, service document and source kept, history count 1 |
| `salesTimeoutKeepsServiceDocuments` | Sales `TIMED_OUT`, service documents kept |
| `serviceTimeoutKeepsSalesDocuments` | Service `TIMED_OUT`, sales document kept |
| `bothSourcesFailWithoutDocuments` | `FAILED`, empty list, history count 0 |
| `unexpectedExceptionFailsThatSourceOnly` | `IllegalStateException` fails only that source |
| `nullResponseIsFailureRatherThanEmptySuccess` | Null is `FAILED`, the other empty list stays `SUCCESS` |
| `callsBothPortsConcurrently` | Both ports are inside the call at the same time |
| `overallDeadlineTimesOutSourcesThatHaveNotFinished` | Shared deadline marks both `TIMED_OUT` and still saves history |
| `deadlineDoesNotDiscardASourceThatAlreadySucceeded` | Finished sales result survives a service deadline |
| `historyFailurePropagates` | `IllegalStateException: database unavailable` leaves the method |

Not covered here, and not required to block this phase: a production executor bean, a test that the wired deadline is exactly 3 seconds, and a document that arrives with the opposite source and is relabeled. Adapter tests already cover ignoring a source field in JSON.

## Architecture compliance

`SearchDocumentsService` depends on `SalesDocumentPort`, `ServiceDocumentPort`, and `SearchHistoryRepository`. It does not construct an adapter or a repository. Domain types do not import Spring or infrastructure. History is still a domain record with no database identity. This phase does not persist rows; Phase 5 owns that.

## Remaining risks

- Wiring must pass `AGGREGATION_DEADLINE`, a bounded executor, and the two adapters. Until that bean exists, the 3-second budget is only a constant.
- Pool threads can outlive the search result by the remainder of the HTTP timeout. The pool size has to assume two occupied threads per search for that long.
- A history failure fails the search after the external calls have already succeeded. That matches the documented decision. The documents are not returned to the caller when save throws.

## Final recommendation

**PASS WITH MINOR ISSUES.**

The aggregation rules, the shared deadline, the concurrency test, and the history-failure behavior are in place. Do not start a rewrite of this service. The follow-up is to bound and supply the executor when the service is connected, and to keep the adapter timeouts inside the 3-second budget.
