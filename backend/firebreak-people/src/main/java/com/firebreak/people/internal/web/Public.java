package com.firebreak.people.internal.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The endpoint is reachable without a session because it carries its own proof (the signed acknowledgement token). The app's
 * security chain must list it too; a drift test compares the chain with every handler carrying an annotation of this name.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Public {}
