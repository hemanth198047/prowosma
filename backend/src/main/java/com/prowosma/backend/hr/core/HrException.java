package com.prowosma.backend.hr.core;

import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Map;

/** An HR error a person can act on: a stable code, a plain message and optional detail. */
public class HrException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> detail = new LinkedHashMap<>();

    public HrException(HttpStatus status, String code, String message) { super(message); this.status = status; this.code = code; }
    public HrException with(String key, Object value) { detail.put(key, value); return this; }
    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
    public Map<String, Object> getDetail() { return detail; }

    public static HrException notFound(String what) { return new HrException(HttpStatus.NOT_FOUND, "NOT_FOUND", "That " + what + " doesn't exist, or you don't have access to it."); }
    public static HrException forbidden(String message) { return new HrException(HttpStatus.FORBIDDEN, "FORBIDDEN", message); }
    public static HrException invalid(String code, String message) { return new HrException(HttpStatus.BAD_REQUEST, code, message); }
    public static HrException conflict(String code, String message) { return new HrException(HttpStatus.CONFLICT, code, message); }
}
