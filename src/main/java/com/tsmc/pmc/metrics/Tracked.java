package com.tsmc.pmc.metrics;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method to be timed by {@link TrackedAspect} and emit
 * {@code app.service.duration.seconds} with class + method tags.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Tracked {
    /** Optional override for the method tag. Defaults to actual method name. */
    String value() default "";
}