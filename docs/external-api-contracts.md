# External API contracts

The assessment brief and this repository do not contain an official Sales System or Service System specification. Nothing in this document is an official external API contract.

The shapes below are mock assumptions approved for this submission. They exist so the adapters and WireMock tests share one fixture. A different real contract can be mapped behind the same ports without changing `Document`.

`Document` has `id`, `name`, `type`, `createdAt`, `reference`, and `source`. These mocks supply the first five fields under different JSON names. `source` is not read from either payload. The adapter, added in a later step, sets `SALES` or `SERVICE`.

## Sales mock

| Item | Assumption |
| --- | --- |
| Method | `GET` |
| Path | `/vehicles/{vin}/documents` |
| Base URL | `docviewer.sales.base-url`, required, absolute `http` or `https` |
| Path parameter | `vin`, the validated VIN value |
| Authentication | None |

```json
{
  "salesDocuments": [
    {
      "documentId": "s-1",
      "title": "Order",
      "documentType": "CONTRACT",
      "createdAt": "2024-05-01T10:15:30Z",
      "externalReference": "SO-1"
    }
  ]
}
```

| JSON field | `Document` field |
| --- | --- |
| `documentId` | `id` |
| `title` | `name` |
| `documentType` | `type` |
| `createdAt` | `createdAt` |
| `externalReference` | `reference` |

`createdAt` is an ISO-8601 instant. Unknown JSON fields are ignored. The sales adapter maps this body onto `Document` and sets `source` to `SALES`.

## Service mock

| Item | Assumption |
| --- | --- |
| Method | `GET` |
| Path | `/vehicles/{vin}/repair-orders` |
| Base URL | `docviewer.service.base-url`, required, absolute `http` or `https` |
| Path parameter | `vin`, the validated VIN value |
| Authentication | None |

```json
{
  "repairOrders": [
    {
      "orderId": "r-1",
      "description": "Brake service",
      "category": "REPAIR",
      "openedAt": "2024-05-01T10:15:30Z",
      "documentKey": "RO-1"
    }
  ]
}
```

| JSON field | `Document` field |
| --- | --- |
| `orderId` | `id` |
| `description` | `name` |
| `category` | `type` |
| `openedAt` | `createdAt` |
| `documentKey` | `reference` |

`openedAt` is an ISO-8601 instant. Unknown JSON fields are ignored. The service adapter maps this body onto `Document` and sets `source` to `SERVICE`.

## Responses and timeouts

These rules are also assumptions. They match the approved Step 3.1 decisions.

| Situation | Result |
| --- | --- |
| HTTP 200 and a JSON array of documents | Success. Order is the array order. |
| HTTP 200 and an empty array | Success with no documents. |
| HTTP 404 | Source failure. It is not an empty success. |
| Any other non-success HTTP status | Source failure. |
| Body that cannot be read, a null list, or more than 100 documents | Source failure. Enforced by the adapter in a later step. |
| Connection failure | Source failure. |
| Connect timeout or response timeout | Source timeout. |
| A failed call | Not retried. |

| Setting | Property | Default |
| --- | --- | --- |
| Connect timeout | `docviewer.external.connect-timeout` | 1 second |
| Response timeout | `docviewer.external.response-timeout` | 1.5 seconds |

Both clients use the same timeout values. Each client has its own base URL and its own `RestClient`. No secret or credential is part of this contract.
