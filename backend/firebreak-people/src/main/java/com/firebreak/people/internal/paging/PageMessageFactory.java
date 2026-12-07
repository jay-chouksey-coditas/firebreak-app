package com.firebreak.people.internal.paging;

import com.firebreak.people.api.spi.PageMessage;
import org.springframework.stereotype.Component;

/**
 * Builds the outbound text of a page. A restricted incident leaks only its number and severity: no title and no custom
 * message (FR-DEC-07, NFR-08).
 */
@Component
public class PageMessageFactory {

    public static final int MAX_MESSAGE_CODE_POINTS = 8000;

    public PageMessage of(PageRow page) {
        String id = page.incidentNumber() == null ? "incident" : "INC-" + page.incidentNumber();
        String severity = page.severity() == null ? "" : " " + page.severity();
        if (page.restricted()) {
            return new PageMessage(page.incident(), page.incidentNumber(), page.severity(), null, id + severity + ": you are needed in a restricted incident");
        }
        String text = id + severity + ": " + (page.title() == null ? "" : page.title());
        if (page.message() != null && !page.message().isBlank()) {
            text = text + " - " + page.message();
        }
        return new PageMessage(page.incident(), page.incidentNumber(), page.severity(), page.title(), text);
    }
}
