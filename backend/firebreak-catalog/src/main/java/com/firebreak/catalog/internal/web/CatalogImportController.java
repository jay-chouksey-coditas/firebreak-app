package com.firebreak.catalog.internal.web;

import com.firebreak.catalog.api.CatalogImport;
import com.firebreak.catalog.api.ImportRequest;
import com.firebreak.catalog.api.ImportResult;
import com.firebreak.catalog.internal.imports.ImportDocumentParser;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bulk import (specs 7, 7.1). The body is read as raw bytes so the parser, not the framework, decides what is a valid
 * document, how big it may be and which media types are accepted. Only Admins may import (checked in the service).
 */
@RestController
@RequestMapping("/api/v1/service-catalog")
class CatalogImportController {

    private final CatalogImport imports;
    private final ImportDocumentParser parser;
    private final CallerContext caller;

    CatalogImportController(CatalogImport imports, ImportDocumentParser parser, CallerContext caller) {
        this.imports = imports;
        this.parser = parser;
        this.caller = caller;
    }

    @PostMapping(path = "/import", consumes = "*/*")
    ServiceRequests.ImportDto importCatalog(@RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(defaultValue = "false") boolean prune,
            @RequestHeader(name = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
            @RequestBody(required = false) byte[] body) {
        var org = caller.org();
        var actor = caller.actor();
        ImportResult result = imports.importServices(org, actor, new ImportRequest(parser.parse(body, contentType), dryRun, prune));
        return ServiceRequests.ImportDto.of(result);
    }
}
