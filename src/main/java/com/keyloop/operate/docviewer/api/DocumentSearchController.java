package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.application.port.in.SearchDocumentsUseCase;
import com.keyloop.operate.docviewer.domain.model.AggregationStatus;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import com.keyloop.operate.docviewer.domain.model.Vin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * Searches the documents held for one vehicle.
 * Every accepted call runs a new search and records one history row, including when both sources fail.
 */
@RestController
public class DocumentSearchController {

    private final SearchDocumentsUseCase searchDocuments;
    private final DocumentSearchMapper mapper = new DocumentSearchMapper();

    public DocumentSearchController(SearchDocumentsUseCase searchDocuments) {
        this.searchDocuments = Objects.requireNonNull(searchDocuments, "searchDocuments");
    }

    @Operation(
            summary = "Search documents for one vehicle",
            description = """
                    Accepts one VIN and returns the documents found for that vehicle.
                    Letters are trimmed and uppercased before the search. A value that is not 17 \
                    characters from A-Z and 0-9, excluding I, O, and Q, is rejected.
                    Each accepted call queries Sales and Service and stores one search-history row, \
                    including when both sources fail. Repeating the call stores another row.
                    Both sources succeeding, including with empty lists, is SUCCESS. \
                    One source succeeding is PARTIAL_SUCCESS and the response contains only that source's documents. \
                    Neither source succeeding is HTTP 502, not an empty 200.
                    """)
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "SUCCESS or PARTIAL_SUCCESS.",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = DocumentSearchResponse.class),
                            examples = {
                                    @ExampleObject(name = "SUCCESS", value = """
                                            {
                                              "vin": "1HGCM82633A004352",
                                              "aggregationStatus": "SUCCESS",
                                              "salesStatus": "SUCCESS",
                                              "serviceStatus": "SUCCESS",
                                              "documents": [
                                                {
                                                  "id": "sales-1",
                                                  "name": "Order form",
                                                  "type": "PDF",
                                                  "createdAt": "2024-01-01T00:00:00Z",
                                                  "reference": "sales-1-ref",
                                                  "source": "SALES"
                                                },
                                                {
                                                  "id": "service-1",
                                                  "name": "Repair order",
                                                  "type": "PDF",
                                                  "createdAt": "2024-01-01T00:00:00Z",
                                                  "reference": "service-1-ref",
                                                  "source": "SERVICE"
                                                }
                                              ]
                                            }
                                            """),
                                    @ExampleObject(name = "PARTIAL_SUCCESS", value = """
                                            {
                                              "vin": "1HGCM82633A004352",
                                              "aggregationStatus": "PARTIAL_SUCCESS",
                                              "salesStatus": "SUCCESS",
                                              "serviceStatus": "FAILED",
                                              "documents": [
                                                {
                                                  "id": "sales-1",
                                                  "name": "Order form",
                                                  "type": "PDF",
                                                  "createdAt": "2024-01-01T00:00:00Z",
                                                  "reference": "sales-1-ref",
                                                  "source": "SALES"
                                                }
                                              ]
                                            }
                                            """)
                            })),
            @ApiResponse(
                    responseCode = "400",
                    description = "The VIN is missing or malformed. Neither source is called and no history row is stored.",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(value = """
                                    {
                                      "title": "Invalid VIN",
                                      "status": 400,
                                      "detail": "VIN must be 17 characters from A-Z and 0-9, excluding I, O, and Q"
                                    }
                                    """))),
            @ApiResponse(
                    responseCode = "502",
                    description = """
                            Neither source succeeded. The body has no documents array. \
                            salesStatus and serviceStatus are FAILED or TIMED_OUT. Both timeouts use this status.
                            """,
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(value = """
                                    {
                                      "title": "Document sources unavailable",
                                      "status": 502,
                                      "detail": "Sales and Service did not return documents.",
                                      "salesStatus": "FAILED",
                                      "serviceStatus": "TIMED_OUT"
                                    }
                                    """))),
            @ApiResponse(
                    responseCode = "503",
                    description = """
                            The search pool could not accept the work. This is not a rate limit. \
                            No history row is stored. The detail does not describe the pool.
                            """,
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(value = """
                                    {
                                      "title": "Search unavailable",
                                      "status": 503,
                                      "detail": "The search could not be accepted."
                                    }
                                    """))),
            @ApiResponse(
                    responseCode = "500",
                    description = "The search could not be saved, or an unexpected failure occurred. The detail does not include the internal error.",
                    content = @Content(
                            mediaType = "application/problem+json",
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = @ExampleObject(value = """
                                    {
                                      "title": "Search failed",
                                      "status": 500,
                                      "detail": "The search could not be completed."
                                    }
                                    """)))
    })
    @GetMapping("/api/v1/vehicles/{vin}/documents")
    ResponseEntity<?> search(
            @Parameter(
                    description = """
                            Vehicle identification number. Surrounding spaces are removed and letters are uppercased. \
                            The stored form is 17 characters from A-Z and 0-9, excluding I, O, and Q.
                            """,
                    required = true,
                    example = "1HGCM82633A004352")
            @PathVariable String vin) {
        DocumentSearchResult result = searchDocuments.search(Vin.parse(vin));
        if (result.aggregationStatus() == AggregationStatus.FAILED) {
            return ApiExceptionHandler.sourcesUnavailable(result);
        }
        return ResponseEntity.ok(mapper.toResponse(result));
    }
}
