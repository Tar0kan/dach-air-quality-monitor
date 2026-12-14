package io.github.tar0kan.dachairquality.client;

public class OpenAqClientException extends RuntimeException {

    private final int httpStatus;
    private final Long retryAfterSeconds;

    public OpenAqClientException(String message, Throwable cause) {
        this(message, cause, -1, null);
    }

    public OpenAqClientException(String message) {
        this(message, null, -1, null);
    }

    public OpenAqClientException(String message, Throwable cause, int httpStatus, Long retryAfterSeconds) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public boolean isRateLimited() {
        return httpStatus == 429;
    }

    /** Seconds the server asked us to wait, parsed from a Retry-After header, if present. */
    public Long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
