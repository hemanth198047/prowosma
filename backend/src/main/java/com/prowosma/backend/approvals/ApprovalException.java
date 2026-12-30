package com.prowosma.backend.approvals;

import org.springframework.http.HttpStatus;

public class ApprovalException extends RuntimeException {
    private final HttpStatus status; private final String code;
    public ApprovalException(HttpStatus status, String code, String message) { super(message); this.status = status; this.code = code; }
    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
    public static ApprovalException notFound() { return new ApprovalException(HttpStatus.NOT_FOUND, "NOT_FOUND", "That approval doesn't exist, or it isn't yours to see."); }
    public static ApprovalException forbidden(String code, String m) { return new ApprovalException(HttpStatus.FORBIDDEN, code, m); }
    public static ApprovalException invalid(String m) { return new ApprovalException(HttpStatus.BAD_REQUEST, "INVALID", m); }
    public static ApprovalException conflict(String code, String m) { return new ApprovalException(HttpStatus.CONFLICT, code, m); }
}
