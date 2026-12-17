package com.prowosma.backend.crm.core;

import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Map;

/** An error a person can act on: a stable code, a plain message, and optional detail (such as the duplicate records found). */
public class CrmException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> detail = new LinkedHashMap<>();

    public CrmException(HttpStatus status, String code, String message) { super(message); this.status = status; this.code = code; }

    public CrmException with(String key, Object value) { detail.put(key, value); return this; }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
    public Map<String, Object> getDetail() { return detail; }

    public static CrmException notFound(String what) { return new CrmException(HttpStatus.NOT_FOUND, "NOT_FOUND", "That " + what + " doesn't exist, or you don't have access to it."); }
    public static CrmException forbidden(String message) { return new CrmException(HttpStatus.FORBIDDEN, "FORBIDDEN", message); }
    public static CrmException invalid(String message) { return new CrmException(HttpStatus.BAD_REQUEST, "INVALID", message); }
    public static CrmException conflict(String code, String message) { return new CrmException(HttpStatus.CONFLICT, code, message); }
}
