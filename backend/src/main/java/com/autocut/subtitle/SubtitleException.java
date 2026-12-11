package com.autocut.subtitle;

import org.springframework.http.HttpStatus;

import java.util.Map;

/**
 * Ngoại lệ nghiệp vụ cho phân hệ phụ đề (ví dụ 422 FFMPEG_NO_LIBASS, 400 định dạng không hợp lệ).
 */
public class SubtitleException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Map<String, Object> details;

    public SubtitleException(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public SubtitleException(HttpStatus status, String code, String message, Map<String, Object> details) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = details != null ? details : Map.of();
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
