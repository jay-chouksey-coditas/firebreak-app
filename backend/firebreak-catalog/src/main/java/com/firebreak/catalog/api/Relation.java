package com.firebreak.catalog.api;

/** How a suggested service relates to the affected ones. Precedence when several apply: AFFECTED, UPSTREAM, DOWNSTREAM. */
public enum Relation { AFFECTED, UPSTREAM, DOWNSTREAM }
