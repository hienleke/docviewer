# Phase 6.2.1 report

Unexpected runtime failures from the document search now use the same HTTP 500 problem response as a persistence failure. Invalid VIN, partial success, total source failure, and Spring’s own 404 and 405 responses are unchanged.

## 1. Audit findings

`ApiExceptionHandler` had two exception methods:

- `InvalidVinException` returned 400 and used the exception’s fixed message.
- `DataAccessException` and `IllegalStateException` returned 500 with the fixed title `Search failed` and detail `The search could not be completed.` The exception was logged and its message was not copied.

`NullPointerException` and any other `RuntimeException` did not match those methods. They reached Spring Boot’s default error response. That response is a different JSON shape. With the current configuration it omits the exception message, because `server.error.include-message`, `include-stacktrace`, and `include-exception` are unset and Boot’s default is to hide them. A later change to those settings would expose the message. The approved 500 body was therefore not guaranteed for every internal failure.

`InvalidVinException` extends `RuntimeException`. A broader handler must stay less specific than the VIN handler, or a bad VIN becomes 500.

Total failure is not an exception. `DocumentSearchController` still returns 502 when `aggregationStatus` is `FAILED`, for both `FAILED` and `TIMED_OUT`.

Spring MVC reports a missing route as 404 and an unsupported method as 405 through `ServletException` types such as `NoResourceFoundException` and `HttpRequestMethodNotSupportedException`. Those do not extend `RuntimeException`. Some client errors do, and they implement `ErrorResponse`, including `ResponseStatusException` and a path-variable conversion failure. Catching every `Exception` would turn the 405 path into 500. Catching every `RuntimeException` without a guard would do the same to an `ErrorResponse`.

The 502 response and the controller’s success path do not go through the exception handler. There was no second mapping for the same failure.

## 2. Exception handling changes

`searchFailed` now handles `RuntimeException`. `DataAccessException` and `IllegalStateException` still reach it because both extend `RuntimeException`. `NullPointerException` and any other runtime failure use that same method.

If the runtime exception implements `ErrorResponse`, the method throws it again. Spring then applies that exception’s own status. The VIN handler is unchanged and is a closer match than `RuntimeException`, so `InvalidVinException` stays 400.

No new exception type and no new library were added. `SearchDocumentsService`, the domain, the ports, persistence, and the external adapters were not modified.

## 3. HTTP status mapping

| Scenario | HTTP |
| --- | --- |
| Invalid VIN | 400, existing problem body |
| `SUCCESS` and `PARTIAL_SUCCESS` | 200 |
| `aggregationStatus` `FAILED` | 502, with `salesStatus` and `serviceStatus` |
| Persistence failure and any other runtime failure that is not an `ErrorResponse` | 500, `Search failed` / `The search could not be completed.` |
| Unknown route | 404, Spring’s response |
| Unsupported method | 405, Spring’s response |

## 4. Information disclosure

The 500 body is built from fixed text. The handler does not read `getMessage()`. The new tests reject a response that contains the thrown message, `NullPointerException`, an adapter name, a JDBC URL, or a password. The server log still receives the exception.

The 400 detail remains `InvalidVinException.getMessage()`, which does not contain the rejected VIN.

## 5. Tests added

`DocumentSearchControllerTest` gained four tests:

- `aNullPointerFailureHidesTheExceptionMessage`
- `anUnexpectedRuntimeFailureHidesTheExceptionMessage`
- `anUnknownRouteStaysNotFound`
- `anUnsupportedMethodStaysMethodNotAllowed`

The existing persistence, invalid VIN, and 502 tests were left in place rather than copied.

## 6. Test result

Command, with `JAVA_HOME` set to Homebrew OpenJDK 21.0.12.1:

```text
mvn test
```

Result at 2026-11-30T19:00:15+07:00:

```text
Tests run: 77, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

`DocumentSearchControllerTest`: 13 tests, 0 failures. `SearchDocumentsServiceTest`: 13 tests, 0 failures.

## 7. Remaining limitations

`Error` and checked exceptions other than the Spring MVC exceptions are not rewritten by this handler. A missing route or the wrong method still uses Spring’s response, which is not the search problem body. OpenAPI and the README request example are still not part of this step.
