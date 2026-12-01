# Phase 5.3 report

Step 5.3 registers the existing `SearchDocumentsService` with Spring and proves that a search through that bean writes one `search_history` row. `search` was not changed.

## 1. Audit findings

Inspected before the wiring change:

- `SearchDocumentsService` is a final class with no Spring annotations. Its behavior is the constructor collaborators plus `search`. Registering it does not require a change to that method.
- The constructor needs the two document ports, `SearchHistoryRepository`, an `Executor`, a `Clock`, and the aggregation deadline. The ports and the repository already have one implementation each: `SalesDocumentAdapter`, `ServiceDocumentAdapter`, and `JdbcSearchHistoryRepository`. There was no `Executor` bean and no `Clock` bean, so a factory has to supply both and pass `SearchDocumentsService.AGGREGATION_DEADLINE`.
- `DocviewerApplication` scans `com.keyloop.operate.docviewer`. The adapter is a `@Component`, but nothing constructed the service, so a running application did not persist a search.
- Existing tests did not cover that path. `SearchDocumentsServiceTest` builds the service by hand and mocks the repository. `JdbcSearchHistoryRepositoryTest` calls `save` directly. `SearchHistorySchemaTest` inserts SQL. None of them asks Spring for the service and then reads the row produced by `search`.
- `@Transactional` is on `JdbcSearchHistoryRepository.save` only. That method is one `INSERT`, and it runs after both external calls have finished. There is no second database operation in the same business action. Putting `@Transactional` on `search` would hold a connection during the Sales and Service calls. That boundary stays where it is.

## 2. Spring wiring

Created `infrastructure.config.SearchDocumentsConfiguration`. It is the only new production class.

The factory calls the existing constructor:

- `SalesDocumentPort` and `ServiceDocumentPort`, which resolve to the current adapters
- `SearchHistoryRepository`, which resolves to `JdbcSearchHistoryRepository`
- a dedicated executor named `documentSearchExecutor`: 2 threads, a queue of 8, and `AbortPolicy`
- `Clock.systemUTC()`
- `SearchDocumentsService.AGGREGATION_DEADLINE` (3 seconds)

No second repository was added. The service class was not annotated, so the application package still has no Spring or JDBC import. The integration tests replace the two document ports with Mockito doubles and keep the real JDBC adapter. `docker compose up` is not required. The suite uses `jdbc:tc:postgresql:16-alpine`.

## 3. Integration tests

`SearchDocumentsPersistenceIntegrationTest` calls the Spring-created service:

| Test | What it checks |
| --- | --- |
| `successfulSearchPersistsOneHistoryRow` | `SUCCESS`, sales documents then service documents, one row, both statuses `SUCCESS`, count 3, timestamp |
| `partialFailurePersistsTheSuccessfulSource` | `PARTIAL_SUCCESS`, count 2, sales `SUCCESS`, service `FAILED` |
| `bothSourcesFailAndTheHistoryRowIsStillSaved` | `FAILED`, empty document list, both statuses `FAILED`, count 0, row still present |
| `persistenceFailurePropagatesFromTheWiredService` | renaming the table makes `search` throw `DataAccessException`, and no row is stored |
| `springInjectsTheServiceAndTheJdbcRepository` | the injected service is the context bean, the only `SearchHistoryRepository` bean is `jdbcSearchHistoryRepository`, and its target is `JdbcSearchHistoryRepository` |

Each test uses its own VIN and deletes only those four VINs afterward. PostgreSQL `timestamptz` stores microseconds, so the timestamp assertion compares both instants truncated to microseconds.

## 4. Transaction decision

The transaction remains the single insert inside `JdbcSearchHistoryRepository.save`. Spring's transaction proxy is the object injected into the service. A failed insert rolls that statement back, the exception leaves `search`, and the caller does not receive a result.

There is no multi-statement transaction to roll back. No extra write was added to manufacture one, and `search` was not annotated with `@Transactional`. The new test asserts that the service class has no `@Transactional` annotation.

## 5. Test command and result

Command, with `JAVA_HOME` set to Homebrew OpenJDK 21.0.12.1:

```text
mvn test
```

Result at 2026-11-30T18:43:26+07:00:

```text
Tests run: 61, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

`SearchDocumentsPersistenceIntegrationTest`: 5 tests, 0 failures, 0.451 s. Flyway applied version 1 on PostgreSQL 16.15. Testcontainers 1.21.4. Docker server 29.5.2. `docker compose up` was not run.

## 6. Remaining limitations

The service is a Spring bean, and there is still no REST endpoint that calls it. A search whose pool and queue are both full is rejected by `AbortPolicy`. A call that misses the aggregation deadline is still not interrupted. The persistence-failure test renames `search_history` for the duration of that method and renames it back before the method returns.

## 7. Phase 4 business rules

`SearchDocumentsService.search` was not modified. Aggregation status, source order, partial failure, total failure, and history-after-both-calls behave as they did in Phase 4. The unit tests for that class still pass: 13 tests, 0 failures.
