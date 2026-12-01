# Phase 3.1 report

Step 3.1 adds the mock contract, external DTOs, and two `RestClient` beans. It does not add adapters, WireMock, persistence, or a controller. `SalesDocumentPort`, `ServiceDocumentPort`, and `SearchDocumentsService` were not changed. `SearchDocumentsService` is still not a Spring bean.

## Design

The assessment does not publish a Sales or Service contract. `docs/external-api-contracts.md` records the approved mock assumptions: different JSON shapes, HTTP 200 with an empty array as success, HTTP 404 as a source failure, a 1-second connect timeout, and a 2-second response timeout. The DTO fields map onto the existing `Document` fields `id`, `name`, `type`, `createdAt`, and `reference`. No domain field was added. `source` is absent from both payloads.

DTOs live in `infrastructure.sales` and `infrastructure.service`. Domain and application do not import them.

Both clients use `ClientHttpRequestFactoryBuilder.jdk()` from Spring Boot 3.5.16. That builder's `JdkClientHttpRequestFactory` sets the connect timeout on `java.net.http.HttpClient` and the response timeout with `setReadTimeout(Duration)`. Spring Framework 6.2.19 exposes both operations. No HTTP library was added. `pom.xml` is unchanged. WireMock waits for Step 3.3.

Timeouts are shared under `docviewer.external` so the two numbers are not copied into each client. Base URLs stay separate and required: `docviewer.sales.base-url` and `docviewer.service.base-url`. Each `RestClient` is built from a new prototype `RestClient.Builder`, with its own JDK request factory. No credential is configured.

`src/test/resources/application.properties` supplies `http://sales.test` and `http://service.test` so the existing Spring context test can start. Those hosts are placeholders. The main property file does not set a base URL.

## Files

- `docs/external-api-contracts.md`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/config/ExternalApiConfiguration.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/config/ExternalApiProperties.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/config/SalesApiProperties.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/config/ServiceApiProperties.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/config/HttpBaseUrl.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/sales/SalesDocumentResponse.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/sales/SalesDocumentsResponse.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/service/ServiceRepairOrderResponse.java`
- `src/main/java/com/keyloop/operate/docviewer/infrastructure/service/ServiceRepairOrdersResponse.java`
- `src/main/resources/application.properties`
- `src/test/resources/application.properties`
- `src/test/java/com/keyloop/operate/docviewer/infrastructure/config/ExternalApiConfigurationTest.java`
- `src/test/java/com/keyloop/operate/docviewer/infrastructure/sales/SalesDocumentsResponseTest.java`
- `src/test/java/com/keyloop/operate/docviewer/infrastructure/service/ServiceRepairOrdersResponseTest.java`

## Tests

Command: `mvn test` with `JAVA_HOME` set to Homebrew OpenJDK 21.0.12.1.

`BUILD SUCCESS`. Tests run: 41. Failures: 0. Errors: 0. Skipped: 0.

New tests cover property binding, separate `RestClient` beans, both timeout values on `JdkClientHttpRequestFactory`, a missing base URL, a non-HTTP URL, and a zero or negative timeout. DTO tests read the documented JSON, including an empty array and an ignored `source` field.

These tests read the factory settings. They do not open a socket, so connect and response timeouts are not yet proven against a slow or unreachable server. That belongs with WireMock in Step 3.3.

## Boundary check

Domain and application have no import of `infrastructure`. The new beans are named `salesRestClient` and `serviceRestClient`. Nothing in this step calls either client.
