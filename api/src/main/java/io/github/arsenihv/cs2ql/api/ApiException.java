package io.github.arsenihv.cs2ql.api;

/** A request the API refuses, with the HTTP status and a short machine-readable code (docs/api.md, "Errors"). */
public final class ApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;

    public ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }
}
