package com.firebreak.archfixtures.app.admin.internal;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Violates: a module streaming SSE itself. */
public class OwnSse {
    SseEmitter emitter;
}
