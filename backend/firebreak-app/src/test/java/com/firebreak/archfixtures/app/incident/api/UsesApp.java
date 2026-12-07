package com.firebreak.archfixtures.app.incident.api;

import com.firebreak.archfixtures.app.app.security.FirstContext;

/** Violates: a module depending on app. */
public class UsesApp {
    FirstContext context;
}
