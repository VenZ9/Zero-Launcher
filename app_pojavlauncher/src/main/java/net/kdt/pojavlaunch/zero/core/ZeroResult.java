package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Explicit outcome container used across Zero system APIs so failures are
 * structured, observable, and recoverable without swallowed exceptions.
 */
public final class ZeroResult<T> {

    @Nullable
    private final T mValue;
    @Nullable
    private final ZeroError mError;

    private ZeroResult(@Nullable T value, @Nullable ZeroError error) {
        this.mValue = value;
        this.mError = error;
    }

    @NonNull
    public static <T> ZeroResult<T> ok(@Nullable T value) {
        return new ZeroResult<>(value, null);
    }

    @NonNull
    public static <T> ZeroResult<T> fail(@NonNull ZeroError error) {
        return new ZeroResult<>(null, Objects.requireNonNull(error, "error"));
    }

    @NonNull
    public static <T> ZeroResult<T> fail(@NonNull ZeroError.Code code,
                                         @NonNull String component,
                                         @NonNull String message) {
        return fail(ZeroError.of(code, component, message));
    }

    @NonNull
    public static <T> ZeroResult<T> fail(@NonNull ZeroError.Code code,
                                         @NonNull String component,
                                         @NonNull String message,
                                         @Nullable String detail) {
        return fail(ZeroError.of(code, component, message, detail));
    }

    public boolean isSuccess() {
        return mError == null;
    }

    public boolean isFailure() {
        return mError != null;
    }

    @Nullable
    public T getValue() {
        return mValue;
    }

    @Nullable
    public ZeroError getError() {
        return mError;
    }

    @NonNull
    public T requireValue() {
        if (mError != null) {
            throw new IllegalStateException("Result failed: " + mError);
        }
        if (mValue == null) {
            throw new IllegalStateException("Result succeeded with null value");
        }
        return mValue;
    }

    public interface Mapper<T, R> {
        R apply(T input) throws Exception;
    }

    @NonNull
    public <R> ZeroResult<R> map(@NonNull String component, @NonNull Mapper<T, R> mapper) {
        if (mError != null) {
            return ZeroResult.fail(mError);
        }
        try {
            return ZeroResult.ok(mapper.apply(mValue));
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(
                    ZeroError.Code.INTERNAL_ERROR,
                    component,
                    "Result transformation failed",
                    t
            ));
        }
    }
}
