package com.tradenotbook.meridian.api;

/**
 * L2 — controlled error channel: controllers throw this to produce the
 * exact status/message JSON the frontend expects
 * ({"error": "..."}), e.g. 400/404/409.
 */
public class ApiException extends RuntimeException {

    private final int status;

    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(400, message);
    }

    public static ApiException notFound(String message) {
        return new ApiException(404, message);
    }

    public static ApiException conflict(String message) {
        return new ApiException(409, message);
    }

    public int status() {
        return status;
    }
}
