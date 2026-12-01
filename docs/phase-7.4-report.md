# Phase 7.4 — Regression Fix and Verification

VIN validation is restored, and the full Maven suite completed after the Docker engine was restarted. No circuit breaker, retry, metrics, tracing, WebFlux, schema, or response-DTO changes were added.

## Files

Modified:

- `src/main/java/com/keyloop/operate/docviewer/domain/model/Vin.java`
- `src/test/java/com/keyloop/operate/docviewer/domain/model/VinTest.java`
- `src/test/java/com/keyloop/operate/docviewer/api/DocumentSearchControllerTest.java`
- `src/test/java/com/keyloop/operate/docviewer/api/ActuatorHealthTest.java`
- `src/test/resources/application.properties`
- `docs/external-api-contracts.md`
- `README.md` (invalid-VIN section only)

Created:

- `docs/phase-7.4-report.md`

The workspace is not a git repository, so there was no git diff to inspect. The files above are the only ones changed for this phase.

## VIN validation

`Vin.parse` trims the input and uppercases it with `Locale.ROOT`. The value must then match `^[A-HJ-NPR-Z0-9]{17}$`. That is exactly 17 letters or digits, excluding `I`, `O`, and `Q`. A null, blank, short, long, or otherwise invalid value throws `InvalidVinException` before `SearchDocumentsUseCase` is called. The exception message does not include the rejected text.

`VinTest` covers:

- `1HGCM82633A004352`
- lowercase `1hgcm82633a004352`
- leading and trailing spaces
- 16 characters
- 18 characters
- a VIN containing `I`, `O`, or `Q`
- a hyphen

`DocumentSearchControllerTest` requests `1HGCM82633A00435I`, `1HGCM82633A00435O`, and `1HGCM82633A00435Q`. Each response is HTTP 400 `application/problem+json` with the fixed invalid-VIN detail, and `SearchDocumentsUseCase` has no interactions.

## Testcontainers

Docker Desktop 29.5.2 was running. The client and server API version was 1.54, and the daemon minimum was 1.40. `postgres:16-alpine` was already present locally (`721873c34ceb`). Testcontainers 1.21.4 uses docker-java 3.4.2, connects over `unix:///var/run/docker.sock`, and already requests API 1.44. `~/.testcontainers.properties` selects `UnixSocketClientProviderStrategy`. Ryuk 0.12.0 is enabled.

The failure was not a missing image, a Ryuk setting, or the database URL. Create and ping succeeded. `POST /containers/{id}/start` never returned a response. The container stayed in `Created`, with an empty start time and no logs. The test thread blocked in `HijackingHttpRequestExecutor` while reading the response header. docker-java 3.4.2 sends that POST without `Content-Length`. Setting `DOCKER_API_VERSION=1.44` did not unblock it, and the same hang happened for Ryuk before PostgreSQL. `docker start` of an already created container returned in under a second while the Java call was blocked.

After several of those unanswered start calls, `docker start` and `docker run` also stopped returning, while `docker info` and `docker ps` still worked. Restarting Docker Desktop cleared the engine. The same start request then returned `204 No Content`, and both Ryuk and `postgres:16-alpine` started in under a second. The Compose services had no restart policy, so they were started again with `docker compose up -d`. Postgres, Sales mock, and Service mock were healthy after that.

If start calls hang again, restart the engine and rerun the suite. Do not disable the tests, replace PostgreSQL, or turn Ryuk off.

```bash
docker version
docker images postgres:16-alpine
docker ps -a --filter ancestor=postgres:16-alpine
docker desktop restart
docker compose up -d
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
mvn test
```

## Actuator

`ActuatorHealthTest` passed, 3 tests, 0 failures.

- With Sales at `http://sales.test` and Service at `http://service.test`, a document search returns HTTP 502 and both sources are `unreachable`. Liveness and readiness stay `UP`.
- Stopping the PostgreSQL container makes readiness HTTP 503 `DOWN`. Liveness stays `UP`.
- Starting that container on the same host port `55432` makes readiness `UP` again. Liveness stays `UP`.
- `/actuator/env`, `/actuator/beans`, `/actuator/configprops`, and `/actuator/metrics` are HTTP 404.
- The log line `Exposing 1 endpoint beneath base path '/actuator'` was present.
- The test also reads `src/main/resources/application.properties` and checks that exposure is `health`, probes are enabled, liveness is `livenessState`, and readiness is `readinessState,db`.

`src/test/resources/application.properties` is the `application.properties` seen by Spring tests, so the same four management lines are repeated there. Without them, `/actuator/health/liveness` was HTTP 404 during this phase.

## Documentation

`docs/external-api-contracts.md` now lists the response timeout as 1.5 seconds, matching `docviewer.external.response-timeout=1500ms`. The README invalid-VIN section matches the restored rule and the HTTP 400 response. The documented health paths and `mvn test` command are already correct.

## Tests

JDK 21.0.12.1. Every stage below was executed. Passed means the Maven run finished with no failures and no errors. There were no skipped tests. Nothing in the final suite was blocked.

| Stage | Command | Result |
| --- | --- | --- |
| 1. VIN and controller | `mvn -Dtest=VinTest,DocumentSearchControllerTest test` | Passed. 20 tests (Vin 6, controller 14). |
| 2. Correlation and MDC | `mvn -Dtest=RequestCorrelationFilterTest,MdcPropagatingExecutorTest test` | Passed. 7 tests (filter 5, executor 2). |
| 3. Search service | `mvn -Dtest=SearchDocumentsServiceTest test` | Passed. 14 tests. |
| 4. External API configuration | `mvn -Dtest=ExternalApiConfigurationTest test` | Passed. 6 tests. |
| 5. Actuator health | `mvn -Dtest=ActuatorHealthTest test` | Passed. 3 tests. |
| 6. External adapter | `mvn -Dtest=ExternalDocumentAdapterTest test` | Passed. 9 tests. |
| 7. Persistence | `mvn -Dtest=SearchDocumentsPersistenceIntegrationTest,JdbcSearchHistoryRepositoryTest,SearchHistorySchemaTest test` | Passed. 11 tests (5, 4, and 2). |
| 8. OpenAPI | `mvn -Dtest=OpenApiDocumentationTest test` | Passed. 2 tests. |
| 9. Full suite | `mvn test` | Passed. 93 tests, 0 failures, 0 errors, 0 skipped. `BUILD SUCCESS`. |

`MdcPropagatingExecutorTest` prints `IllegalStateException: boom` from a task that is expected to throw. That test passed.

Before the Docker Desktop restart, Testcontainers runs were blocked in container start and produced no Surefire summary. Those runs are not counted as test failures. The results above were recorded after the engine answered start requests again.

## Remaining limitations

- Testcontainers 1.21.4 does not time out the container-start read. If Docker Desktop stops answering that call, `mvn test` waits until the process is killed.
- The actuator settings have to be kept in both property files because the test resource replaces the main resource of the same name.
- Readiness recovery was verified by stopping and starting the Testcontainers database on a fixed host port. Pausing the container was not used: a paused PostgreSQL process leaves the JDBC read blocked, so the health request does not return.
