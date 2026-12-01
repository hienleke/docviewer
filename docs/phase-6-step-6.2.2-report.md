# Phase 6.2.2 report

Swagger UI and the OpenAPI document are available for the existing search endpoint. No search, persistence, or adapter behavior was changed. There was no README in the repository, so `README.md` is new.

## 1. Springdoc version

`org.springdoc:springdoc-openapi-starter-webmvc-ui:2.8.17`.

2.8.17 is the latest 2.8 release. Its release notes build that line against Spring Boot 3.5.13. This project uses Spring Boot 3.5.16, the same 3.5 generation. The running tests still report Spring Boot 3.5.16, so the dependency did not replace the Boot version. Only the WebMVC UI starter was added. WebFlux was not added.

## 2. OpenAPI configuration

No Springdoc properties were added. The starter’s defaults are in use:

- OpenAPI JSON: `/v3/api-docs`
- Swagger UI: `/swagger-ui.html`, which redirects to `/swagger-ui/index.html`

`DocumentSearchController.search` now carries the operation description, the VIN parameter, and the response examples. The method body is unchanged. `DocumentSearchResponse` and `DocumentResponse` carry schema descriptions for the fields that already exist. Domain classes were not annotated.

## 3. Documented endpoint

`GET /api/v1/vehicles/{vin}/documents`

The description states that a valid VIN is trimmed and uppercased, that each accepted call queries Sales and Service and stores one history row, that one failed source returns `PARTIAL_SUCCESS` with HTTP 200, and that neither source succeeding returns HTTP 502.

| Code | Body |
| --- | --- |
| 200 | `DocumentSearchResponse`. Examples for `SUCCESS` and `PARTIAL_SUCCESS` use `id`, `name`, `type`, `createdAt`, `reference`, and `source`. |
| 400 | Problem detail titled `Invalid VIN`, with the existing validation message. |
| 502 | Problem detail titled `Document sources unavailable`, plus `salesStatus` and `serviceStatus`. No `documents` array. |
| 500 | Problem detail titled `Search failed`, with the fixed detail. |

The generated document is OpenAPI 3.1.0. `vin` is required.

## 4. README

`README.md` covers the search problem, the four layers, the technologies that are actually on the classpath, JDK 21, Maven, Docker, and Docker Compose, Compose startup, the fact that Sales and Service mocks are not in this repository, the two paths the adapters call, the database environment variables, `mvn spring-boot:run`, curl examples, Swagger UI, `mvn test`, and shutdown.

The success and partial JSON samples are labeled as the contract. They are not claimed as output from a mock server.

## 5. Commands

JDK used for the run: Homebrew OpenJDK 21.0.12.1. Maven 3.10.2.

```text
mvn test
```

PostgreSQL was already accepting connections on port 5432. `docker compose up` was not run. Port 8080 was already taken by another Spring process, which returned 404 for `/v3/api-docs`. This build was started separately:

```text
mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8090
```

The log contained `Started DocviewerApplication`. The process was then stopped. Maven reported exit code 143 because that process was terminated. That is the shutdown, not a failed start.

## 6. Test result

`mvn test` finished at 2026-11-30T19:07:58+07:00:

```text
Tests run: 79, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

`OpenApiDocumentationTest` contributed 2 tests: `/v3/api-docs` describes the search operation and its four response codes, and `/swagger-ui.html` redirects to `/swagger-ui/index.html`, which returns HTML. `DocumentSearchControllerTest` remained 13 tests, 0 failures. The Spring context for the application test still starts with the new dependency.

## 7. Requests executed against the process on port 8090

| Request | Result |
| --- | --- |
| `GET /v3/api-docs` | 200, `application/json`, OpenAPI 3.1.0, responses 200, 400, 500, and 502 |
| `GET /swagger-ui.html` | 302 to `/swagger-ui/index.html` |
| `GET /swagger-ui/index.html` | 200, `text/html` |
| `GET /api/v1/vehicles/1HGCM82633A00435I/documents` | 400, title `Invalid VIN`, the existing detail |
| `GET /api/v1/vehicles/1HGCM82633A004352/documents` | 502, `salesStatus` `FAILED`, `serviceStatus` `FAILED` |

Nothing was listening on 8081 or 8082, so the 502 is both connections being refused. It is not a response produced by a Sales or Service mock. No 200 document list and no partial result were collected from an external server.

## 8. Remaining limitations

Success and partial responses cannot be demonstrated from this repository alone. The mock servers are not included, and WireMock is only used inside the test suite. Swagger UI’s Try it out calls the live search, so it writes a history row for a valid VIN. The assessment’s AI collaboration narrative is not part of this README.
