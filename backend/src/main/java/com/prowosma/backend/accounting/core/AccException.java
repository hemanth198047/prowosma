package com.prowosma.backend.accounting.core;

import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Map;

/** An accounting error a person can act on: a stable code, a plain message and optional detail. */
public class AccException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> detail = new LinkedHashMap<>();

    public AccException(HttpStatus status, String code, String message) { super(message); this.status = status; this.code = code; }

    public AccException with(String key, Object value) { detail.put(key, value); return this; }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
    public Map<String, Object> getDetail() { return detail; }

    public static AccException notFound(String what) { return new AccException(HttpStatus.NOT_FOUND, "NOT_FOUND", "That " + what + " doesn't exist, or you don't have access to it."); }
    public static AccException forbidden(String message) { return new AccException(HttpStatus.FORBIDDEN, "FORBIDDEN", message); }
    public static AccException invalid(String message) { return new AccException(HttpStatus.BAD_REQUEST, "INVALID", message); }
    public static AccException invalid(String code, String message) { return new AccException(HttpStatus.BAD_REQUEST, code, message); }
    public static AccException conflict(String code, String message) { return new AccException(HttpStatus.CONFLICT, code, message); }
}
