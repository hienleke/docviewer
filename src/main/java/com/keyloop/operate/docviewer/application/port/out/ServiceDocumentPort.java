package com.keyloop.operate.docviewer.application.port.out;

import com.keyloop.operate.docviewer.domain.model.Document;
import com.keyloop.operate.docviewer.domain.exception.SourceFailureException;
import com.keyloop.operate.docviewer.domain.exception.SourceTimeoutException;
import com.keyloop.operate.docviewer.domain.model.Vin;

import java.util.List;

/**
 * Outbound call to the Service System API.
 * An empty list is a successful response with no documents.
 * {@link SourceTimeoutException} means the call missed its deadline.
 * {@link SourceFailureException} means the source returned an error or an unreadable body.
 */
public interface ServiceDocumentPort {

    List<Document> findByVin(Vin vin);
}
