# Requirements

Scenario D, Unified Document Viewer, from the Keyloop technical assessment (Operate domain).

Items marked **Assessment** are stated by the brief. Items marked **Assumption** are decisions made because the brief leaves the behavior unspecified. Assumptions are not additional assessment requirements.

## 1. Business Overview

A dealership user needs one place to find the documents held for a vehicle. Those documents live in two separate systems: the Sales System and the Service System.

This submission implements the backend. A client submits one Vehicle Identification Number (VIN). The backend asks both systems and returns one list. Each document in that list shows which system it came from. The two external systems are mocks. The user interface is represented by a callable API and a documented request, which the assessment allows when the backend is the implemented layer.

## 2. Business Goals

| ID | Goal | Source |
| --- | --- | --- |
| G-1 | A user can search with one VIN instead of querying each dealership system. | Assessment |
| G-2 | The result is one list of documents from both systems. | Assessment |
| G-3 | The user can tell which system produced each document. | Assessment |
| G-4 | The backend remains useful when a dependency is slow or unavailable, within the failure behavior adopted in section 8. | Assumption, in support of the assessment's reliability expectation |

## 3. Functional Requirements

| ID | Requirement | Source |
| --- | --- | --- |
| FR-1 | A client can submit a single VIN and request the documents for that vehicle. | Assessment |
| FR-2 | For every accepted search, the backend requests documents from the Sales System API and from the Service System API. | Assessment |
| FR-3 | The two requests run concurrently. | Assessment |
| FR-4 | Documents from both systems are normalized into one unified result. | Assessment |
| FR-5 | Every document in the result identifies its source system as Sales or Service. | Assessment |
| FR-6 | The implemented layer is a REST API. The user interface is stubbed with a documented request a reviewer can execute. | Assessment, backend track |
| FR-7 | The backend stores data in a relational database. | Assessment, backend track |
| FR-8 | Automated tests validate the core search and aggregation behavior. | Assessment |

The brief does not define validation errors, partial failure, timeouts, or what the database stores. Those decisions are in sections 6, 7, and 8.

## 4. Non-Functional Requirements

The assessment requires the design and implementation to account for scalability, performance, reliability, maintainability, and observability. It sets no numeric targets.

| ID | Requirement | Source |
| --- | --- | --- |
| NFR-1 | The design accounts for concurrent VIN searches. The assessment sets no throughput or availability target. | Assessment, scalability |
| NFR-2 | Because the external calls run concurrently, the wait for both results follows the slower call. | Assessment, performance, follows from FR-3 |
| NFR-3 | The design accounts for dependency failure. The concrete outcomes are the assumptions in section 8, including the rule that a failure is not reported as a successful empty list. | Assessment, reliability; outcomes are assumptions |
| NFR-4 | The unified document is independent of each external system's raw response shape. | Assessment, maintainability, follows from FR-4 |
| NFR-5 | The system design describes logging, metrics, and tracing. Making each source outcome distinguishable in those records is A-14. | Assessment, observability; detail is A-14 |
| NFR-6 | A client-visible error describes the outcome in plain language and omits internal exception text and stack traces. | Assumption |

## 5. Integration Requirements

| ID | Requirement | Source |
| --- | --- | --- |
| IR-1 | The Sales dependency is a mocked Sales System API. | Assessment |
| IR-2 | The Service dependency is a mocked Service System API. | Assessment |
| IR-3 | The backend calls those mocks. It does not call a production dealership environment. | Assessment |
| IR-4 | Each mock's address is configuration, so a demo and the automated tests can supply their own endpoints. | Assumption |
| IR-5 | The published brief contains no request path, payload, or error format for either mock. The shapes in A-6 are the contract this submission will implement against. | Assessment gap, closed by assumption |

## 6. Data Requirements

| ID | Requirement | Source |
| --- | --- | --- |
| DR-1 | The search key is one VIN. | Assessment |
| DR-2 | The unified result is one set of documents from the two systems, and each document carries its source system. Which documents remain when a system does not answer is A-1. | Assessment; failure case is A-1 |
| DR-3 | The assessment does not define the other document attributes. This submission uses the attributes in A-4. | Assumption |
| DR-4 | A relational database is part of the backend. | Assessment |
| DR-5 | Documents remain in the external systems. The database stores one search-history record per search that reached those systems: the VIN, the time, the outcome of each source, and the number of documents returned. | Assumption |
| DR-6 | A rejected VIN is not stored. | Assumption |

## 7. Error and Failure Scenarios

The assessment does not describe these cases. The outcomes below are the adopted assumptions from section 8. Each one has a matching acceptance criterion.

| ID | Situation | Adopted outcome | Source |
| --- | --- | --- | --- |
| EF-1 | The VIN is missing or malformed. | The search is rejected. Neither external system is called. Nothing is stored. | Assumption A-3, A-11 |
| EF-2 | Both sources return documents. | One result lists Sales documents first, then Service documents. Both sources are successful. | Assumption A-8, plus FR-4 and FR-5 |
| EF-3 | A source returns successfully with no documents. | That source is successful. Its empty list is not a failure. | Assumption A-9 |
| EF-4 | One source fails or times out, and the other succeeds. | The result contains the successful source's documents. Each source has its own outcome: success, failure, or timeout. | Assumption A-1 |
| EF-5 | Both sources fail or time out. | The search is an error. The document list is empty. Both outcomes are still recorded, including the history row. | Assumption A-1, A-10 |
| EF-6 | A source returns a body that cannot be read, or fails for an unexpected reason. | That source is a failure. The other source is unaffected. The client does not receive the exception text. | Assumption A-1, NFR-6 |
| EF-7 | The history record cannot be saved after the external calls. | The search fails. It is not reported as a successful search. | Assumption A-10 |
| EF-8 | An external call fails once. | The backend does not retry it. | Assumption A-7 |

A timeout and a source failure stay distinct outcomes. Both exclude that source's documents.

## 8. Assumptions

| ID | Assumption |
| --- | --- |
| A-1 | If one mocked system is unavailable or too slow, the search still returns the other system's documents and reports each source's outcome. If both are unavailable, the search is an error and the document list is empty. The assessment does not require this partial-failure behavior. It is adopted so one outage does not hide the documents that are available. |
| A-2 | There is no authentication or per-user authorization. |
| A-3 | A VIN is 17 characters from `A–Z` and `0–9`, excluding `I`, `O`, and `Q`. Surrounding spaces are ignored and letters are treated without case sensitivity. The check digit is not validated. |
| A-4 | A unified document has an identifier, a name, a type, a created time, a reference, and a source. The reference identifies the document in the originating system. This service does not download the file. |
| A-5 | The source on each document is assigned by this service from the system it called. A source value inside an external payload is not trusted. |
| A-6 | The mocks use different JSON shapes, fixed fixtures, and a document lookup by VIN. A response that indicates the vehicle has no documents in that system is a successful empty list. Any other client or server error, a timeout, a connection failure, or an unreadable body is a failure of that source. |
| A-7 | Failed calls are not retried. The client may search again. |
| A-8 | Sales documents are ordered ahead of Service documents. Order within each source follows the mock's order. The same external identifier may appear twice when the source differs. |
| A-9 | A successful response with zero documents is success. |
| A-10 | The stored record is search history, as defined in DR-5. Documents are not copied into the database. If the history record cannot be saved, the search fails. |
| A-11 | History is written only after both external calls have finished, including when both calls failed. |
| A-12 | Each mock returns a small list, bounded by 100 documents. Larger result sets are outside this submission. |
| A-13 | Connect time is limited to 1 second and response time to 1.5 seconds (`docviewer.external.response-timeout=1500ms`) for each external call. Those two values are local defaults and can be configured. The search's aggregation deadline is a separate 3 second constant, `SearchDocumentsService.AGGREGATION_DEADLINE`. It is not the HTTP read timeout. |
| A-14 | Observability is satisfied by a request identifier in the logs, timings for each external call and for the search, and a health signal that includes the database. A separate tracing product is not required. |
| A-15 | Client-visible errors use a short title, status, and detail. They omit exception class names, messages from internal failures, and stack traces. |

## 9. Constraints

**Assessment constraints**

- The submission covers Scenario D only.
- One service layer is implemented fully. This submission implements the backend and stubs the user interface.
- The Sales and Service systems are mocks.
- Where the brief is silent, the chosen behavior is documented here rather than left implicit.
- The submission includes a system design document (architecture diagram, component roles, data flow, technology choices and why they were chosen, observability, and how generative AI was used in design), a README with build, run, and test instructions, an AI collaboration narrative, tests of the core business logic, and a short video. The video is a presentation deliverable and is not part of the running software.

**Selected technology constraints**

These were chosen for this submission. The assessment does not mandate them.

- Java 21
- Spring Boot 3
- Maven
- A synchronous HTTP API
- PostgreSQL as the relational database

## 10. Acceptance Criteria

Each criterion is observable by an automated test, a documented request against a running service, or inspection of the named deliverable.

**Assessment behavior**

| ID | Criterion | Verifies |
| --- | --- | --- |
| AC-1 | Given a VIN the service accepts, when a client searches, then the backend sends a request to the Sales mock and a request to the Service mock. | FR-2, IR-1, IR-2 |
| AC-2 | During that search, the two external requests are in progress at the same time. | FR-3, NFR-2 |
| AC-3 | The client receives one result containing the documents from both successful sources. | FR-1, FR-4, G-2 |
| AC-4 | Every document in that result identifies Sales or Service as its source. | FR-5, G-3 |
| AC-5 | A reviewer can run the search with the documented request and no graphical user interface. | FR-6 |
| AC-6 | The running backend uses a relational database on the search path. The row written for a search is defined by AC-19. | FR-7, DR-4, DR-5 |
| AC-7 | Automated tests cover successful aggregation of the two sources, including the source on each document, without depending on a manual demonstration. | FR-8 |
| AC-8 | The system design document contains an architecture diagram, the role of each component, the data flow, the chosen technologies and the reasons for them, the observability approach, and a description of how generative AI was used during design. | Assessment deliverable |
| AC-9 | The README states how to build, run, and test the service, and contains an AI collaboration narrative. | Assessment deliverable |

**Adopted assumptions**

| ID | Criterion | Verifies |
| --- | --- | --- |
| AC-10 | Given a missing or malformed VIN, when a client searches, then the service rejects the request, makes no external call, and writes no database row. | EF-1, A-3 |
| AC-11 | Given a successful source with no documents, when the search completes, then that source is reported as successful and contributes no documents. | EF-3, A-9 |
| AC-12 | Given one source that fails or times out and one source that succeeds, when the search completes, then the result contains only the successful source's documents and reports the two outcomes separately. | EF-4, A-1 |
| AC-13 | Given both sources failing or timing out, when the search completes, then the client receives an error, the document list is empty, and a history row records both outcomes. | EF-5, A-1, A-10 |
| AC-14 | Given an unreadable body or an unexpected failure from one source, when the other source succeeds, then only the failing source is marked failed and the error shown to the client contains no exception text or stack trace. | EF-6, NFR-6 |
| AC-15 | Given a history write that fails after both external calls, when the search completes, then the client receives an error. | EF-7, A-10 |
| AC-16 | Given a failed external call, when that call has failed once, then the backend does not repeat it as part of the same search. | EF-8, A-7 |
| AC-17 | Sales documents appear before Service documents, and each group keeps the order returned by its mock. | A-8 |
| AC-18 | A document returned by the Sales call is labeled Sales even if the payload names another source, and the same rule applies to Service. | A-5 |
| AC-19 | The stored history row contains the VIN, the time of the search, the outcome of each source, and the number of documents in the unified result. It does not contain document file bytes. | DR-5, A-10 |

## 11. Out of Scope

- Scenarios A, B, and C of the assessment.
- A graphical user interface. The backend track stubs that layer.
- Authentication, authorization, and multi-tenant access control.
- Downloading, rendering, converting, or annotating document files.
- Connecting to production Sales or Service systems.
- Copying external documents into the local database.
- Pagination beyond the limit in A-12, caching, message queues, and additional services.
- Automatic retries.
- The video recording itself. The assessment asks for it as a separate submission artifact.
