# Phase 5.1 report

Step 5.1 adds the `search_history` table, Flyway, and the database connection. It does not add a `SearchHistoryRepository` adapter. `SearchDocumentsService`, `SearchHistoryRepository`, and the domain records were not changed.

## Files

Created:

- `src/main/resources/db/migration/V1__create_search_history.sql`
- `src/test/java/com/keyloop/operate/docviewer/infrastructure/persistence/SearchHistorySchemaTest.java`
- `docs/phase-5-database-design.md`

Modified:

- `pom.xml`
- `src/main/resources/application.properties`
- `src/test/resources/application.properties`
- `compose.yaml`

## Schema decisions

The table matches `SearchHistory`: VIN, search time, sales status, service status, and document count. `id` is an identity primary key because the domain record has no id and `save` does not return one.

`AggregationStatus` is not stored. It is derived from the two source statuses. Documents, raw API JSON, and file bytes are not stored. VIN is not unique.

Statuses are the Java enum names in `varchar(16)`, checked in SQL. `searched_at` is `timestamptz`. The count must be zero when neither source succeeded.

One index, `(vin, searched_at desc)`, supports lookup by VIN. There is no second index.

## Migration

`V1__create_search_history.sql` is the first migration. There was no earlier Flyway script. Flyway's location is `classpath:db/migration`.

## Configuration

The JDBC URL, username, and password come from `DOCVIEWER_DB_URL`, `DOCVIEWER_DB_USERNAME`, and `DOCVIEWER_DB_PASSWORD`. The local defaults are `jdbc:postgresql://localhost:5432/docviewer`, user `docviewer`, password `docviewer`. That password is only the local Compose default.

`compose.yaml` was an empty service map. It now starts `postgres:16-alpine` with the same database name, user, and password. The application cannot migrate or start without a database once Flyway is on the classpath, and Compose was already the project's local runtime file.

Dependencies added, versions managed by Spring Boot 3.5.16:

- `spring-boot-starter-jdbc`, so Flyway has a `DataSource`. Step 5.2 will use `JdbcClient` from this starter.
- `flyway-core` and `flyway-database-postgresql`
- `postgresql` at runtime
- `org.testcontainers:postgresql` for tests only

JPA and R2DBC were not added.

Tests override the datasource with `jdbc:tc:postgresql:16-alpine:///docviewer`, so the suite does not need the Compose container.

## Verification

Command, with `JAVA_HOME` set to Homebrew OpenJDK 21.0.12.1:

```bash
mvn test
```

Result: `BUILD SUCCESS`. Tests run: 52. Failures: 0. Errors: 0. Skipped: 0. Finished 2026-11-30T18:32.

Flyway logged, against Testcontainers PostgreSQL 16.15:

```text
Migrating schema "public" to version "1 - create search history"
Successfully applied 1 migration to schema "public", now at version v1
```

`SearchHistorySchemaTest` then checked that version 1 succeeded, that the six columns exist in order, that a valid row can be inserted, and that a positive document count with both sources unsuccessful is rejected.

`docker compose up` was not run. The migration that executed is the Testcontainers database, not the Compose service.

## Remaining risks

- The running application still does not write history. `SearchDocumentsService` is not a Spring bean, and there is no adapter. That is Step 5.2.
- Starting the application without PostgreSQL fails at Flyway. Local startup needs `docker compose up -d` or the three `DOCVIEWER_DB_*` variables.
- `char(17)` stores the VIN without padding only when the value is already 17 characters. The check constraint and the schema test cover that case.

## Business logic

`SearchDocumentsService.search` is unchanged. The domain invariants are unchanged. The new schema test reads SQL directly and does not implement `SearchHistoryRepository`.
