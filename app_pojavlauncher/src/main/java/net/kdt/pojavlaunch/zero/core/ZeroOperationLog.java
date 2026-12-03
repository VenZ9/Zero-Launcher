package net.kdt.pojavlaunch.zero.core;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Lightweight, process-safe structured operation log shared by Zero core services.
 * Records bounded recent entries in memory, scrubs secrets before retention, and
 * emits safe Android Log entries when running on device.
 */
public final class ZeroOperationLog {

    public enum Level {
        DEBUG,
        INFO,
        WARN,
        ERROR
    }

    public static final class Entry {
        public final long timestampEpochMs;
        @NonNull public final Level level;
        @NonNull public final String component;
        @NonNull public final String operation;
        @Nullable public final ZeroError.Code errorCode;
        @NonNull public final String message;

        Entry(long timestampEpochMs,
              @NonNull Level level,
              @NonNull String component,
              @NonNull String operation,
              @Nullable ZeroError.Code errorCode,
              @NonNull String message) {
            this.timestampEpochMs = timestampEpochMs;
            this.level = level;
            this.component = component;
            this.operation = operation;
            this.errorCode = errorCode;
            this.message = message;
        }
    }

    public interface Sink {
        void onEntry(@NonNull Entry entry);
    }

    private static final String LOG_TAG = "ZeroCore";
    private static final int DEFAULT_CAPACITY = 200;

    private final int mCapacity;
    private final ArrayDeque<Entry> mBuffer;
    @Nullable private volatile Sink mSink;

    private static final ZeroOperationLog GLOBAL = new ZeroOperationLog(DEFAULT_CAPACITY);

    public ZeroOperationLog(int capacity) {
        this.mCapacity = Math.max(16, capacity);
        this.mBuffer = new ArrayDeque<>(this.mCapacity);
    }

    @NonNull
    public static ZeroOperationLog global() {
        return GLOBAL;
    }

    public void setSink(@Nullable Sink sink) {
        mSink = sink;
    }

    public void info(@NonNull String component, @NonNull String operation, @NonNull String message) {
        record(Level.INFO, component, operation, null, message);
    }

    public void warn(@NonNull String component, @NonNull String operation, @NonNull String message) {
        record(Level.WARN, component, operation, null, message);
    }

    public void error(@NonNull ZeroError error, @NonNull String operation) {
        record(Level.ERROR, error.component, operation, error.code,
                error.detail != null ? error.message + " | " + error.detail : error.message);
    }

    public void record(@NonNull Level level,
                       @NonNull String component,
                       @NonNull String operation,
                       @Nullable ZeroError.Code errorCode,
                       @NonNull String message) {
        String safeMsg = ZeroSecretRedactor.redact(message);
        Entry entry = new Entry(
                System.currentTimeMillis(),
                level,
                component,
                operation,
                errorCode,
                safeMsg
        );
        synchronized (mBuffer) {
            if (mBuffer.size() >= mCapacity) {
                mBuffer.removeFirst();
            }
            mBuffer.addLast(entry);
        }
        emitToLogcat(entry);
        Sink sink = mSink;
        if (sink != null) {
            try {
                sink.onEntry(entry);
            } catch (Throwable ignored) {
                // Operation logger must never throw back into caller workflows.
            }
        }
    }

    @NonNull
    public List<Entry> snapshot() {
        synchronized (mBuffer) {
            return Collections.unmodifiableList(new ArrayList<>(mBuffer));
        }
    }

    public void clear() {
        synchronized (mBuffer) {
            mBuffer.clear();
        }
    }

    private static void emitToLogcat(@NonNull Entry entry) {
        try {
            String line = "[" + entry.component + ":" + entry.operation
                    + (entry.errorCode != null ? ":" + entry.errorCode.name() : "")
                    + "] " + entry.message;
            switch (entry.level) {
                case DEBUG:
                    Log.d(LOG_TAG, line);
                    break;
                case INFO:
                    Log.i(LOG_TAG, line);
                    break;
                case WARN:
                    Log.w(LOG_TAG, line);
                    break;
                case ERROR:
                    Log.e(LOG_TAG, line);
                    break;
            }
        } catch (Throwable ignored) {
            // Ignored on plain JVM unit tests where android.util.Log is stubbed.
        }
    }
}
