package com.firebreak.admin.internal.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Any member of the organisation (an active user or an API key) may call the endpoint. Set
 * {@code enrolmentAllowed} on the few endpoints an Admin who has not enrolled TOTP yet may still use.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Authenticated {

    boolean enrolmentAllowed() default false;
}
