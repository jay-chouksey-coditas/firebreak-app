package com.firebreak.catalog.internal.web;

import com.firebreak.catalog.internal.imports.ImportDocumentParser;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.Actor;
import com.firebreak.common.ApiError;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import com.firebreak.common.UnauthorizedException;
import java.util.List;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Standalone MockMvc over the real catalog services and controllers, with a settable request context and a stand-in
 * for the app's mapping of the common exceptions (404, 403, 409, 401), which firebreak-app owns.
 */
final class WebHarness {

    /** The caller of the next request. */
    static final class Ctx implements RequestContext {
        OrgId org;
        Actor actor;

        @Override
        public OrgId orgId() {
            return org;
        }

        @Override
        public Actor actor() {
            return actor;
        }
    }

    @RestControllerAdvice
    static class CommonErrors {
        @ExceptionHandler(NotFoundException.class)
        ResponseEntity<ApiError> notFound(NotFoundException e) {
            return body(HttpStatus.NOT_FOUND, e.code(), e.getMessage());
        }

        @ExceptionHandler(ForbiddenException.class)
        ResponseEntity<ApiError> forbidden(ForbiddenException e) {
            return body(HttpStatus.FORBIDDEN, e.code(), e.getMessage());
        }

        @ExceptionHandler(ConflictException.class)
        ResponseEntity<ApiError> conflict(ConflictException e) {
            return body(HttpStatus.CONFLICT, e.code(), e.getMessage());
        }

        @ExceptionHandler(UnauthorizedException.class)
        ResponseEntity<ApiError> unauthorized(UnauthorizedException e) {
            return body(HttpStatus.UNAUTHORIZED, e.code(), e.getMessage());
        }

        private static ResponseEntity<ApiError> body(HttpStatus s, String code, String message) {
            return ResponseEntity.status(s).contentType(MediaType.APPLICATION_JSON).body(new ApiError(code, message, List.of(), null));
        }
    }

    final CatalogFixture f = new CatalogFixture();
    final Ctx ctx = new Ctx();
    final MockMvc mvc;

    WebHarness() {
        ctx.org = f.orgA;
        ctx.actor = f.admin;
        var beans = new StaticListableBeanFactory();
        beans.addBean("ctx", ctx);
        var caller = new CallerContext(beans.getBeanProvider(RequestContext.class));
        mvc = MockMvcBuilders.standaloneSetup(
                        new ServiceController(f.catalog, f.admins, caller),
                        new CatalogImportController(f.imports, new ImportDocumentParser(), caller))
                .setControllerAdvice(new CatalogExceptionAdvice(), new CommonErrors())
                .build();
    }

    void as(OrgId org, Actor actor) {
        ctx.org = org;
        ctx.actor = actor;
    }
}
