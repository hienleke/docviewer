package com.keyloop.operate.docviewer.application.port.in;

import com.keyloop.operate.docviewer.domain.model.DocumentSearchResult;
import com.keyloop.operate.docviewer.domain.model.Vin;

/**
 * Application capability: search the documents held for one vehicle.
 * The VIN is already validated. Adapters and persistence stay behind the outbound ports.
 */
public interface SearchDocumentsUseCase {

    DocumentSearchResult search(Vin vin);
}
