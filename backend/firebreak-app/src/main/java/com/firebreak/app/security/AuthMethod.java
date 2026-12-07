package com.firebreak.app.security;

/**
 * How a request proved who it is. A session token comes from local login or from a one-time sign-in link; admin issues
 * both as the same kind of session, so they are not told apart here (the link user's limits come from the Viewer role
 * and from the incident module's grants, decision A7). SSO sessions and break-glass are v1.
 */
public enum AuthMethod {
    SESSION,
    API_KEY
}
