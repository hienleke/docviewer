# Phase 5.0 – Persistence Readiness Audit

Read-only inspection before adding a database. No production code, test, `pom.xml`, or migration was changed. Maven was not run.

The assessment requires a relational database and does not name a product. This submission already chose PostgreSQL in `docs/requirements.md` and `.cursor/rules/engineering.mdc`. Nothing in the repository configures it yet.

## 1. What must be stored

`SearchHistory` is the only persistence contract. `SearchDocumentsService.search` builds it with `SearchHistory.from(result)` and calls `SearchHistoryRepository.save` after both external calls have finished. `save` returns `void`. The javadoc says a failure must propagate.

Fields on the domain record:

| Field | Persist |
| --- | --- |
| `vin` | Yes. 17-character value already validated by `Vin`. |
| `searchedAt` | Yes. One `Instant` from the search clock. |
| `salesStatus` | Yes. `SUCCESS`, `FAILED`, or `TIMED_OUT`. |
| `serviceStatus` | Yes. Same three values. |
| `documentCount` | Yes. Size of the merged list. Zero when neither source succeeded. |

`SearchHistory` has no id. The record's comment says the repository assigns one when the row is stored. The caller never reads that id back, because `save` returns `void`. The database still needs a primary key.

`AggregationStatus` is derived by `DocumentSearchResult` from the two source statuses. Storing it would duplicate that rule. Do not add the column.

Do not store documents, raw Sales or Service JSON, or file bytes. `Document` is not a persistence model. DR-5 and A-10 already say the external systems keep the documents.

A rejected VIN never reaches `search`, so it is not stored. That behavior stays in `Vin` and must not be reimplemented in SQL.

Domain types have no JPA, JDBC, or table annotations. `SearchHistory` imports only `java.time` and `java.util`.

## 2. Application contract

`SearchHistoryRepository` has one method:

```java
void save(SearchHistory history);
```

`SearchDocumentsService` depends on that port, not on a database class. Save happens only after `await` returns, including when both sources failed or timed out. If `save` throws, the exception leaves `search` and the method does not return a result. `historyFailurePropagates` already locks that behavior with `IllegalStateException: database unavailable`.

The service is not a Spring bean. A repository bean alone does not put a row on the search path until the service is constructed with that repository. Wiring the existing constructor is required for a running search. The method body should stay as it is.

The port has no find method. Phase 5 does not need one to meet DR-5.

## 3. What is already in the repository

| Item | Evidence |
| --- | --- |
| Database configuration | None. `application.properties` has the application name, two timeouts, and two mock base URLs. |
| Profiles | None. |
| `application.yml` | None. |
| Persistence adapter | None. |
| Entity or table mapping | None. |
| Flyway | Not on the classpath. No migration directory. |
| Docker Compose | `compose.yaml` is `services: { }`. |
| PostgreSQL driver | Not in `pom.xml`. |
| Spring Data JDBC | Not in `pom.xml`. |
| Spring Data JPA | Not in `pom.xml`. |
| JDBC starter | Not in `pom.xml`. |
| R2DBC | Not in `pom.xml`. |
| Testcontainers | Not in `pom.xml`. |

`pom.xml` contains `spring-boot-starter-web`, `spring-boot-starter-test`, and `wiremock-standalone`.

## 4. Persistence approach

Use **PostgreSQL**, **Spring JDBC `JdbcClient`**, and **one Flyway migration**.

`JdbcClient` fits a synchronous `void save` that inserts one row. The adapter maps `SearchHistory` to SQL and stays behind the existing port. There is no entity, session, or relationship to map. Spring Boot's JDBC starter supplies HikariCP and transaction management.

Spring Data JPA is named in the engineering rule, but this port does not need it. One insert would still require an entity that can drift from the domain record. The engineering rule also says to avoid an abstraction that does not pay for itself.

Plain JDBC would work and would add manual connection and exception handling that `JdbcClient` already provides.

R2DBC does not fit. The service blocks on `CompletableFuture` and the port is synchronous. A reactive repository would need `block()` or a rewrite of `SearchDocumentsService`.

### Transactions

Put `@Transactional` on the adapter's `save` method. The transaction is one `INSERT`. It starts after both HTTP calls have finished, so a slow or failed database statement does not hold a transaction open across the Sales and Service calls.

Let `DataAccessException` propagate. Do not catch it and return. Do not translate it inside the domain. A later controller can hide the exception text from the client. The existing unit test continues to prove that a thrown exception fails the search.

### Connections

One Hikari pool, configured from `spring.datasource.url`, `username`, and `password`. No credentials in git. Local defaults may point at the Compose database; a password in Compose for local development is acceptable only if it is the documented local password and not a real secret.

### Flyway

One versioned script, `V1__create_search_history.sql`. Flyway runs it on startup. Do not use `ddl-auto`. Do not add a second migration until the table changes. `schema.sql` would also create one table, but Flyway keeps that script ordered and visible to a reviewer.

### Tests

Testcontainers PostgreSQL, with Flyway applying the same script the application uses. The test calls the adapter, then reads the row with SQL because the port has no query method. Do not start the Sales or Service mocks for this test.

## 5. Minimum schema

One table, `search_history`.

| Column | Type | Constraint |
| --- | --- | --- |
| `id` | `bigint generated always as identity` | Primary key. Assigned by the database. Not part of `SearchHistory`. |
| `vin` | `char(17)` | Not null. Check that it matches `^[A-HJ-NPR-Z0-9]{17}$`. |
| `searched_at` | `timestamptz` | Not null. Store the `Instant` in UTC. |
| `sales_status` | `varchar(16)` | Not null. Check `SUCCESS`, `FAILED`, `TIMED_OUT`. |
| `service_status` | `varchar(16)` | Not null. Same check. |
| `document_count` | `integer` | Not null. Check `>= 0`. Check that the count is `0` when both statuses are not `SUCCESS`. |

Store enum names with `Enum.name()`. Do not use a PostgreSQL enum type. A new Java value then needs a check-constraint change, which is visible, and does not require an `ALTER TYPE`.

Index `search_history (vin, searched_at desc)`. The port does not query yet. The index is there so a reviewer can look up one VIN without a second table or a new repository method. No other index.

The check on `document_count` repeats the invariant already enforced by the `SearchHistory` constructor. It stops a bad insert that bypasses the domain.

## 6. Integration tests to write later

- A successful search row round-trips VIN, UTC timestamp, both `SUCCESS` statuses, and the document count.
- A partial search stores `FAILED` or `TIMED_OUT` for one source and a count equal to the successful source only.
- A total failure stores both non-success statuses and `document_count = 0`.
- The database rejects a row whose count is positive while both statuses are not `SUCCESS`.
- The existing `historyFailurePropagates` unit test remains the proof that a save exception fails the search. An integration test does not need to stop PostgreSQL to repeat that.

No test should insert a `Document`, a raw payload, or a file.

## 7. Prerequisites before implementation

1. Approve PostgreSQL, `JdbcClient`, and one Flyway migration instead of JPA or R2DBC.
2. Approve the single `search_history` table and the decision not to store `AggregationStatus` or documents.
3. Add `spring-boot-starter-jdbc`, the PostgreSQL driver, Flyway, and Testcontainers only when implementation starts.
4. Leave `SearchHistory` and `SearchHistoryRepository` signatures unchanged.
5. After the adapter exists, construct `SearchDocumentsService` with that adapter, the two document ports, a bounded executor, a clock, and `AGGREGATION_DEADLINE`. Do not change `search`.

Actuator health for the database is assumption A-14. It is not required to satisfy the minimum save path.

## Verdict

The domain record and the `save` port are enough for Phase 5. The database, driver, migration, adapter, and service wiring are all absent.

Phase 5 is ready to implement after the technology choice in section 4 is approved. The minimum change is one table, one adapter, and one Testcontainers round-trip. Do not add a document table.
