package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Structured, machine-readable error descriptor shared across Zero Profiles,
 * Zero Sync, Zero Diagnostics, and Zero Extensions.
 */
public final class ZeroError {

    public enum Code {
        INVALID_ARGUMENT,
        VALIDATION_FAILED,
        NOT_FOUND,
        ALREADY_EXISTS,
        IO_ERROR,
        MALFORMED_DATA,
        UNSUPPORTED_SCHEMA_VERSION,
        MIGRATION_FAILED,
        SECURITY_VIOLATION,
        PATH_TRAVERSAL,
        SECRET_POLICY_VIOLATION,
        UNAUTHORIZED_PEER,
        CONFLICT,
        CORRUPT_CHECKSUM,
        UNSUPPORTED_OPERATION,
        INTERNAL_ERROR
    }

    @NonNull
    public final Code code;
    @NonNull
    public final String component;
    @NonNull
    public final String message;
    @Nullable
    public final String detail;
    @Nullable
    public final Throwable cause;

    public ZeroError(@NonNull Code code,
                     @NonNull String component,
                     @NonNull String message) {
        this(code, component, message, null, null);
    }

    public ZeroError(@NonNull Code code,
                     @NonNull String component,
                     @NonNull String message,
                     @Nullable String detail,
                     @Nullable Throwable cause) {
        this.code = Objects.requireNonNull(code, "code");
        this.component = component.trim().isEmpty() ? "zero.core" : component.trim();
        this.message = ZeroSecretRedactor.redact(message);
        this.detail = detail == null ? null : ZeroSecretRedactor.redact(detail);
        this.cause = cause;
    }

    @NonNull
    public static ZeroError of(@NonNull Code code, @NonNull String component, @NonNull String message) {
        return new ZeroError(code, component, message);
    }

    @NonNull
    public static ZeroError of(@NonNull Code code,
                               @NonNull String component,
                               @NonNull String message,
                               @Nullable String detail) {
        return new ZeroError(code, component, message, detail, null);
    }

    @NonNull
    public static ZeroError fromException(@NonNull Code code,
                                          @NonNull String component,
                                          @NonNull String message,
                                          @NonNull Throwable cause) {
        String causeMsg = cause.getClass().getSimpleName()
                + (cause.getMessage() != null ? ": " + cause.getMessage() : "");
        return new ZeroError(code, component, message, causeMsg, cause);
    }

    @NonNull
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append('[').append(code.name()).append("] ").append(component).append(": ").append(message);
        if (detail != null && !detail.isEmpty()) {
            sb.append(" (").append(detail).append(')');
        }
        return sb.toString();
    }
}
