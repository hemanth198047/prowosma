package com.prowosma.backend.ops;

import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Map;

/** An inventory or procurement error a person can act on: a stable code, a plain message and optional detail. */
public class OpsException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> detail = new LinkedHashMap<>();

    public OpsException(HttpStatus status, String code, String message) { super(message); this.status = status; this.code = code; }
    public OpsException with(String key, Object value) { detail.put(key, value); return this; }
    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
    public Map<String, Object> getDetail() { return detail; }

    public static OpsException notFound(String what) { return new OpsException(HttpStatus.NOT_FOUND, "NOT_FOUND", "That " + what + " doesn't exist, or you don't have access to it."); }
    public static OpsException forbidden(String message) { return new OpsException(HttpStatus.FORBIDDEN, "FORBIDDEN", message); }
    public static OpsException invalid(String code, String message) { return new OpsException(HttpStatus.BAD_REQUEST, code, message); }
    public static OpsException conflict(String code, String message) { return new OpsException(HttpStatus.CONFLICT, code, message); }
}
