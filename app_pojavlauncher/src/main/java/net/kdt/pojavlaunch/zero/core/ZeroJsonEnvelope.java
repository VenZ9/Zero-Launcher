package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;

import com.google.gson.JsonElement;

/**
 * Standard outer JSON wrapper for all versioned local JSON files stored by Zero systems.
 */
@Keep
public final class ZeroJsonEnvelope {

    public String contractType;
    public int schemaVersion;
    public long updatedAtEpochMs;
    public JsonElement payload;

    public ZeroJsonEnvelope() {}

    public ZeroJsonEnvelope(@NonNull String contractType,
                            int schemaVersion,
                            long updatedAtEpochMs,
                            @NonNull JsonElement payload) {
        this.contractType = contractType;
        this.schemaVersion = schemaVersion;
        this.updatedAtEpochMs = updatedAtEpochMs;
        this.payload = payload;
    }
}
