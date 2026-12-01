# Security Review

Unified Document Viewer. This review was done against the source in this repository. Requirements assumption A-2 states that this assessment has no authentication and no per-user authorization. That assumption is kept.

Severity is the risk in the current assessment deployment: one process, local PostgreSQL, and two WireMock stubs, with no identity provider. It is not a production threat model.

## Findings

| Area | Current State | Risk | Decision | Action |
| --- | --- | --- | --- | --- |
| Authentication | No Spring Security dependency. Every route is reachable without a caller identity. Requirements A-2. | High in a shared network. Informational for this assessment, because the brief does not define an identity. | Do not add a fake login, API key, or `permitAll` security filter. | Document the production assumption: an upstream gateway or an OAuth2 resource server. Not implemented. |
| Authorization | No user, tenant, dealer, or VIN owner. Any caller who can reach the process can search any valid VIN. | High if the API is exposed beyond a trusted network. The payload is vehicle document metadata, not file bytes. | Do not invent an ownership model. | Document the limitation. A later version would authorize the VIN after the caller is authenticated. Not implemented. |
| Rate limiting | No HTTP 429 and no caller counter. The search pool is 2 threads and a queue of 8 with `AbortPolicy`. A rejected submission is HTTP 503, capacity exhaustion of this pool, and does not write history. HTTP 429 is not implemented. Each accepted search still calls both upstreams and inserts one row. | Medium. One client can fill the pool and the history table. The bound is per process, not per caller. | Do not add an in-memory limiter or Redis. | Leave a distributed limit to an API gateway. Map pool rejection to HTTP 503, not HTTP 429 or HTTP 500. |
| Input validation | `Vin.parse` trims, uppercases with `Locale.ROOT`, and requires `^[A-HJ-NPR-Z0-9]{17}$`. Invalid VIN returns HTTP 400 and does not call the use case. `X-Request-ID` accepts only 1–64 characters from `A-Za-z0-9_-`; CR, LF, and other controls are replaced with a UUID before the response header is set. History insert uses named JDBC parameters. Document text is limited to 500 characters and rejects ISO control characters. The 100-document limit runs after Jackson has built the list. | Low for VIN and request id. Medium for a huge upstream JSON, because the list exists before the size check. | Keep the VIN rule. Do not replace the HTTP client. | Document the parse-then-check limit. Field rejection stays in `Document`, shared by both adapters. |
| Secret management | Database user and password `docviewer` are the default in `application.properties` and `compose.yaml`. Tests use `test` / `test`. Sales and Service clients send no credential. Actuator does not expose `env`. HTTP 500 does not echo exception text. | Low for this demo. High if the same password were reused outside Compose. | Keep the local defaults so the documented run steps still work. Do not invent a production secret. | Label the values as local-only. Document environment variables and a secrets manager for deployment. |
| CORS | No CORS configuration. | Informational. There is no browser client in this repository. | Do not add CORS. | A wildcard origin is not configured. Add an allow-list only when a real origin exists. |
| Security headers | `ApiSecurityHeadersFilter` sets `nosniff`, `Cache-Control: no-store`, `X-Frame-Options: DENY`, and `Referrer-Policy: no-referrer` after the chain, including problem, 404, and 405 responses. HSTS and CSP are absent. | Low. Swagger UI is same-origin HTML and does not need those two headers. | Do not add HSTS or CSP in this process. | Keep the four headers. |
| Actuator | `management.endpoints.web.exposure.include=health`. Probes are enabled. Liveness is `livenessState`. Readiness is `readinessState,db`. Tests already expect 404 for `env`, `beans`, `configprops`, and `metrics`. Health details default to hidden. | Low while exposure stays `health`. A later change could reveal the datasource. | Keep the exposure list. Make the disclosure defaults explicit and test the dangerous paths. | Set `show-details` and `show-components` to `never`, and `server.error.include-*` to `never`. Assert `heapdump` and `threaddump` are not exposed. |

## Classification

| Finding | Severity | Bucket |
| --- | --- | --- |
| Unauthenticated access to any VIN | High outside this assessment. Out of scope inside it (A-2). | Deferred |
| No VIN-level authorization | High outside this assessment. Out of scope inside it. | Deferred |
| No distributed rate limit. Pool rejection is HTTP 503 | Medium | 503 is implemented. A gateway limit is deferred |
| Unbounded external document strings and control characters | Medium | Implemented. 500 characters and control characters fail the source |
| Upstream list is fully deserialized before the 100-document check | Medium | Known limitation. HTTP client was not replaced |
| Local database password committed as a development default | Low, if it stays local | Should fix by labeling, not by rotating a fake secret |
| Document responses can be cached | Medium | Implemented: `Cache-Control: no-store` |
| Missing `nosniff`, frame, and referrer headers | Low | Implemented |
| Actuator exposure is already limited | Informational, with a config-drift risk | Implemented: explicit `never` settings and 404 tests |
| No CORS | Informational | No change |
| HSTS and CSP depend on the edge and on Swagger UI | Informational | Deferred |
| WireMock admin ports and PostgreSQL are published by Compose | Low, local demo | Document only |
| Swagger UI and OpenAPI are unauthenticated | Low for a local demo | Deferred. Do not disable; the README uses them |

## Addressed in the implementation

1. Oversized and control-character document fields fail the source and are not copied into the exception message.
2. Response headers: `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`.
3. Explicit error and health disclosure settings, plus tests that `heapdump` and `threaddump` are absent.
4. Comments that the Compose and property passwords are local development values.
5. Pool rejection returns HTTP 503 and does not write history.

## Deferred

| Item | Why it is not in this tree |
| --- | --- |
| OAuth2 resource server / JWT | No issuer, audience, or client is defined. A hardcoded key would be a fake control. |
| VIN authorization | Requires a caller and an ownership source this service does not have. |
| HTTP 429 rate limit | Belongs at a gateway. An in-process map has no stable caller key, does not survive a second replica, and would need Redis to be shared. Redis is not justified. |
| CORS allow-list | No browser origin is known. `allowedOrigins("*")` will not be added. |
| HSTS | This process serves HTTP on port 8080. HSTS belongs on the TLS terminator. |
| Content-Security-Policy | Swagger UI is HTML served by this process. A strict policy would break it unless script hashes are maintained. CSP belongs with the edge or a dedicated UI host. |
| Secrets manager | Deployment concern. The app already reads `DOCVIEWER_DB_URL`, `DOCVIEWER_DB_USERNAME`, and `DOCVIEWER_DB_PASSWORD`. |
| Maximum upstream body size in bytes | `JdkClientHttpRequest` uses `BodyHandlers.ofInputStream()`. Jackson then materializes the response. The 100-document check and the 500-character check run on that object. Jackson's own default string limit is 20,000,000 characters. This application does not lower it. A streaming parser was not added. |
| Disabling Swagger outside local use | The assessment demo uses `/swagger-ui.html`. Shutting it off by default would contradict the run book. |

## Future authentication and authorization

Production, not this build:

1. Terminate TLS and authenticate at the gateway, or add `spring-boot-starter-oauth2-resource-server` with an issuer and audience from configuration.
2. Map the token to a dealer or caller.
3. Decide whether that caller may search the VIN before `SearchDocumentsUseCase.search` is invoked.
4. Keep invalid-VIN handling as HTTP 400. A forbidden VIN would be HTTP 403 and would still not call Sales, Service, or the history insert.

None of those types exist in the code.

## Implemented in this change

| Control | Where |
| --- | --- |
| Document text limited to 500 characters, control characters rejected, rejected text omitted from the exception message | `Document` |
| `nosniff`, `no-store`, `DENY`, `no-referrer`. No CORS header, no HSTS, no CSP | `ApiSecurityHeadersFilter` |
| Header size 8KB. Error `include-message`, `include-binding-errors`, and `include-stacktrace` set to `never` | `application.properties` and the test properties, because the test file replaces the main file on the classpath |
| Health `show-details=never`, `show-components=never`. `env` and `configprops` `show-values=never` | Same property files. Exposure remains `health` |
| Pool rejection mapped to HTTP 503 `Search unavailable`, without history and without pool details | `SearchOverloadedException`, `ApiExceptionHandler` |
| Local password called out as a demo value | `application.properties`, `compose.yaml` |

Authentication, authorization, CORS, HSTS, CSP, HTTP 429, and a secrets manager were not added.

`X-Request-ID` is validated in `RequestCorrelationFilter` before it is stored in MDC or written on the response. An invalid value is replaced and is not logged. `MdcPropagatingExecutor` restores the worker's previous map in `finally`, including when the task throws. The Sales and Service clients send the VIN only in the path. They do not copy `X-Request-ID`.

## Future rate limiting

A gateway should limit requests per authenticated caller, return HTTP 429 with `Retry-After` when the limit is exceeded, and leave this service's 3 second aggregation deadline and the two HTTP timeouts unchanged. This process does not implement that limit. Filling the 2-thread pool returns HTTP 503 from `SearchOverloadedException`, and that path does not write `search_history`.
