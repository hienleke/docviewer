# Phase 5 database design

The assessment requires a relational database and does not name one. This submission uses PostgreSQL, the database already chosen in `docs/requirements.md`. Access is synchronous JDBC. There is no JPA and no R2DBC.

Step 5.1 creates the table and runs it with Flyway. The repository adapter that inserts a `SearchHistory` is Step 5.2 and is not in this change.

## 1. Technology

| Choice | Reason |
| --- | --- |
| PostgreSQL 16 | Selected submission database. `char`, `timestamptz`, and check constraints express the domain rules in SQL. |
| Flyway 11 | One versioned script, applied on startup. No `ddl-auto`. |
| `spring-boot-starter-jdbc` | Provides the `DataSource` Flyway needs. Step 5.2 will use `JdbcClient` from the same starter. |
| PostgreSQL JDBC driver | Runtime driver for that `DataSource`. |

## 2. Schema overview

One table, `search_history`. One row is one search that reached both external calls. Documents stay in the Sales and Service systems.

`AggregationStatus` is not a column. `DocumentSearchResult` derives it from the two source statuses. Storing it would allow the row to disagree with that rule.

## 3. Table `search_history`

| Column | SQL type | Null | Meaning |
| --- | --- | --- | --- |
| `id` | `bigint generated always as identity` | no | Database identity. `SearchHistory` has no id, and `save` returns `void`. |
| `vin` | `char(17)` | no | Validated VIN value. |
| `searched_at` | `timestamptz` | no | The search `Instant`, stored in UTC. |
| `sales_status` | `varchar(16)` | no | `SourceStatus` name. |
| `service_status` | `varchar(16)` | no | `SourceStatus` name. |
| `document_count` | `integer` | no | Size of the merged document list. |

Enum values are the Java names `SUCCESS`, `FAILED`, and `TIMED_OUT`. They are strings with a check constraint, not a PostgreSQL enum type.

## 4. Constraints

- `id` is the primary key.
- `vin` must match `^[A-HJ-NPR-Z0-9]{17}$`.
- Both status columns allow only `SUCCESS`, `FAILED`, and `TIMED_OUT`.
- `document_count` is zero or greater.
- `document_count` must be `0` when neither status is `SUCCESS`. This is the same rule as the `SearchHistory` constructor.
- VIN is not unique. The same vehicle can be searched more than once.

## 5. Index

`search_history_vin_searched_at_idx` on `(vin, searched_at desc)`.

The port has no query method yet. The index supports looking up one VIN with the newest search first. No other index is needed for a single insert.

## 6. Migration strategy

`src/main/resources/db/migration/V1__create_search_history.sql` is the only migration. Flyway records it in `flyway_schema_history`. A later correction must be a new version. This file must not be edited after it has been applied to a shared database.

`spring.flyway.locations` is `classpath:db/migration`.

## 7. Environment configuration

`src/main/resources/application.properties` reads:

| Property | Environment variable | Local default |
| --- | --- | --- |
| `spring.datasource.url` | `DOCVIEWER_DB_URL` | `jdbc:postgresql://localhost:5432/docviewer` |
| `spring.datasource.username` | `DOCVIEWER_DB_USERNAME` | `docviewer` |
| `spring.datasource.password` | `DOCVIEWER_DB_PASSWORD` | `docviewer` |

The password is a local development default so Compose and the application agree. It is not a production credential. Set the three variables in any other environment.

Tests do not use this local database. `src/test/resources/application.properties` points the datasource at a Testcontainers PostgreSQL 16 container.

## 8. Local database startup

`compose.yaml` already existed and had no services. It now defines PostgreSQL because Flyway needs a database before the application can start. The local user, password, and database name match the defaults above.

```bash
docker compose up -d
```

The application then applies `V1__create_search_history.sql` on startup. Stop the database with `docker compose down`.

## 9. Excluded data

Not stored:

- `AggregationStatus`
- `Document` rows
- raw Sales or Service JSON
- document file bytes
- a cache of external responses
