package com.billingengine.common.exception;

import org.springframework.http.HttpStatus;

public class BillingException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public BillingException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public static BillingException notFound(String code, String message) {
        return new BillingException(HttpStatus.NOT_FOUND, code, message);
    }

    public static BillingException conflict(String code, String message) {
        return new BillingException(HttpStatus.CONFLICT, code, message);
    }

    public static BillingException forbidden(String code, String message) {
        return new BillingException(HttpStatus.FORBIDDEN, code, message);
    }

    public static BillingException unauthorized(String code, String message) {
        return new BillingException(HttpStatus.UNAUTHORIZED, code, message);
    }

    public static BillingException badRequest(String code, String message) {
        return new BillingException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static BillingException unprocessable(String code, String message) {
        return new BillingException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }

    public static BillingException paymentRequired(String code, String message) {
        return new BillingException(HttpStatus.PAYMENT_REQUIRED, code, message);
    }
}
