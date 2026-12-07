package com.firebreak.catalog.api;

/** A problem that does not stop an import (v1: on-call reference checks, decision D3). */
public record ImportWarning(int index, String key, String field, String message) {
}
