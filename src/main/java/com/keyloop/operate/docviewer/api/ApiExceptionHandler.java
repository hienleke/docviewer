package com.keyloop.operate.docviewer.api;

import com.keyloop.operate.docviewer.application.exception.SearchOverloadedException;
import com.keyloop.operate.docviewer.domain.exception.InvalidVinException;
import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps client and internal failures to problem responses. Source failures stay inside the search result.
 * Spring MVC exceptions that already carry an HTTP status are left unchanged.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final System.Logger LOG = System.getLogger(ApiExceptionHandler.class.getName());

    static ResponseEntity<ProblemDetail> sourcesUnavailable(DocumentSearchResult result) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_GATEWAY, "Sales and Service did not return documents.");
        problem.setTitle("Document sources unavailable");
        problem.setProperty("salesStatus", result.sales().status().name());
        problem.setProperty("serviceStatus", result.service().status().name());
        return problem(HttpStatus.BAD_GATEWAY, problem);
    }

    @ExceptionHandler(InvalidVinException.class)
    ResponseEntity<ProblemDetail> invalidVin(InvalidVinException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
        problem.setTitle("Invalid VIN");
        return problem(HttpStatus.BAD_REQUEST, problem);
    }

    @ExceptionHandler(SearchOverloadedException.class)
    ResponseEntity<ProblemDetail> overloaded() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE, "The search could not be accepted.");
        problem.setTitle("Search unavailable");
        return problem(HttpStatus.SERVICE_UNAVAILABLE, problem);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ProblemDetail> searchFailed(RuntimeException exception) {
        if (exception instanceof ErrorResponse) {
            throw exception;
        }
        LOG.log(System.Logger.Level.ERROR, "document search failed", exception);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "The search could not be completed.");
        problem.setTitle("Search failed");
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, problem);
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, ProblemDetail problem) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}
