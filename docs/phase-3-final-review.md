# Phase 3 final review

External API integration is in place for the two mock systems. `SearchDocumentsService` was not changed and is still not a Spring bean. Persistence, the REST controller, and aggregation behavior were not part of this phase.

## Architecture boundaries

`SalesDocumentAdapter` implements `SalesDocumentPort`. `ServiceDocumentAdapter` implements `ServiceDocumentPort`. Each adapter owns a package-private client and the `RestClient` bean created in Step 3.1 (`salesRestClient`, `serviceRestClient`).

External DTOs stay in `infrastructure.sales` and `infrastructure.service`. `domain` and `application` do not import `infrastructure`, `RestClient`, or WebClient. There is no `block()`, `Mono`, or `Flux`.

HTTP and Jackson failures are caught in `ExternalSourceCall` and rethrown as `SourceFailureException` or `SourceTimeoutException`. The exception message carries the source name and the outcome. It does not carry the response body. The original exception remains the cause for logs.

## RestClient configuration

Both clients use `ClientHttpRequestFactoryBuilder.jdk()` from Spring Boot 3.5.16. Connect timeout is set on the JDK `HttpClient`. Response timeout is set with `JdkClientHttpRequestFactory.setReadTimeout`. Defaults remain 1 second and 2 seconds through `docviewer.external.connect-timeout` and `docviewer.external.response-timeout`. Base URLs stay independent and required.

`pom.xml` gained one test dependency, `org.wiremock:wiremock-standalone:3.13.1`. It stands in for the Sales and Service mocks. No WebFlux dependency was added.

## Error handling

| Situation | Adapter result |
| --- | --- |
| HTTP 200 and a document array, including an empty array | `List<Document>` |
| HTTP 404, HTTP 500, and any other non-success status | `SourceFailureException` |
| Connection reset | `SourceFailureException` |
| Connect timeout or response timeout | `SourceTimeoutException` |
| Malformed JSON, a null list, an empty body, or a missing required field | `SourceFailureException` |
| More than 100 documents | `SourceFailureException` |

A failed call is not retried. One bad document fails that source, including any valid siblings in the same payload. `SearchDocumentsService` already turns these two exceptions into `FAILED` and `TIMED_OUT`.

## Timeout behavior

The WireMock suite shortens both timeouts to 400 milliseconds.

- A Service response delayed by 2 seconds produces `SourceTimeoutException` with message `service timed out`. WireMock recorded one request.
- A Sales client pointed at `http://192.0.2.1:81` (TEST-NET-1, not a dealership API) with a 400-millisecond connect timeout produces `SourceTimeoutException` with message `sales timed out`.

`ExternalApiConfigurationTest` still checks that the production defaults of 1 second and 2 seconds are the values stored on `JdkClientHttpRequestFactory`. That check reads the factory fields. It does not open a socket.

## DTO mapping

The mock contract in `docs/external-api-contracts.md` is still an assumption, not an official specification.

| `Document` | Sales JSON | Service JSON |
| --- | --- | --- |
| `id` | `documentId` | `orderId` |
| `name` | `title` | `description` |
| `type` | `documentType` | `category` |
| `createdAt` | `createdAt` | `openedAt` |
| `reference` | `externalReference` | `documentKey` |
| `source` | always `SALES` | always `SERVICE` |

List order is preserved. A `source` field inside the JSON is ignored. WireMock tests cover both shapes, an empty array, HTTP 404 and 500, a reset connection, a slow response, malformed JSON, a missing field beside a valid item, a null list, and 101 documents.

## Tests

Command: `mvn test` with Homebrew OpenJDK 21.0.12.1.

`BUILD SUCCESS`. Tests run: 50. Failures: 0. Errors: 0. Skipped: 0.

`ExternalDocumentAdapterTest` contributed 9 tests. No test called a production Sales or Service system.

## Remaining outside this phase

The adapters are Spring beans, but `SearchDocumentsService` is not wired to them yet. `SearchHistoryRepository` still has no implementation. There is no REST controller. PostgreSQL is not on the classpath. Those belong to later phases.
