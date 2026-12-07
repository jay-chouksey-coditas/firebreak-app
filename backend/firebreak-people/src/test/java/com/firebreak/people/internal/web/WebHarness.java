package com.firebreak.people.internal.web;

import com.firebreak.common.ApiError;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import com.firebreak.people.testsupport.PeopleFixture;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * Standalone MockMvc over the real people services and controllers (H2, fake upstream ports) with the caller settable by the
 * test and a stand-in for the app's mapping of the common exceptions (404, 403, 409, 401), which firebreak-app owns.
 */
final class WebHarness {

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

    final PeopleFixture f = new PeopleFixture();
    final MockMvc mvc;

    WebHarness() {
        var module = new SimpleModule("ids");
        idSerializer(module, UserId.class, UserId::value);
        idSerializer(module, OrgId.class, OrgId::value);
        idSerializer(module, IncidentId.class, IncidentId::value);
        idSerializer(module, ServiceId.class, ServiceId::value);
        idSerializer(module, TeamId.class, TeamId::value);
        JsonMapper mapper = JsonMapper.builder().addModule(module).build();
        mvc = MockMvcBuilders.standaloneSetup(
                        new RoleDefinitionController(f.roles, f.caller),
                        new PeopleSettingsController(f.settings, f.caller),
                        new IncidentRolesController(f.assignments),
                        new ParticipantsController(f.participants, f.caller),
                        new OnCallController(f.oncall, f.w.access, f.caller),
                        new PagesController(f.paging, f.tokens, f.w.incidents, f.caller))
                .setControllerAdvice(new PeopleExceptionAdvice(), new CommonErrors())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .build();
    }

    private static <T> void idSerializer(SimpleModule module, Class<T> type, java.util.function.Function<T, UUID> value) {
        module.addSerializer(type, new ValueSerializer<T>() {
            @Override
            public void serialize(T id, JsonGenerator gen, SerializationContext ctx) {
                gen.writeString(value.apply(id).toString());
            }
        });
    }

    /** No authenticated request. */
    void anonymous() {
        f.w.ctx.org = null;
        f.w.ctx.actor = null;
    }
}
