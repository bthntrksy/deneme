package com.tripoqus.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.*;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

@Documented
@Constraint(validatedBy = Utf8ByteLengthValidator.class)
@Target({
    FIELD,
    METHOD,
    PARAMETER,
    ANNOTATION_TYPE,
    TYPE_USE,
    RECORD_COMPONENT
})
@Retention(RUNTIME)
public @interface Utf8ByteLength {

    int max();

    String message() default
        "Value exceeds maximum UTF-8 byte length";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}