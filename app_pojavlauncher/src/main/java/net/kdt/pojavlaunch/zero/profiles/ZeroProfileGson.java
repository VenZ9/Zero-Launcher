package net.kdt.pojavlaunch.zero.profiles;

import androidx.annotation.NonNull;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.util.Map;

/**
 * Builds a Gson instance for Zero Profiles that preserves unknown JSON fields
 * from newer schema minor revisions inside {@link ZeroProfileData.ProfileRecord#preservedUnknownFields}.
 */
public final class ZeroProfileGson {

    private ZeroProfileGson() {}

    @NonNull
    public static Gson create() {
        return new GsonBuilder()
                .setPrettyPrinting()
                .registerTypeAdapterFactory(new UnknownFieldPreservingFactory())
                .create();
    }

    private static final class UnknownFieldPreservingFactory implements TypeAdapterFactory {
        @Override
        @SuppressWarnings("unchecked")
        public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
            if (!ZeroProfileData.ProfileRecord.class.isAssignableFrom(type.getRawType())) {
                return null;
            }
            final TypeAdapter<ZeroProfileData.ProfileRecord> delegate =
                    (TypeAdapter<ZeroProfileData.ProfileRecord>) gson.getDelegateAdapter(this, type);
            final TypeAdapter<JsonElement> elementAdapter = gson.getAdapter(JsonElement.class);

            return (TypeAdapter<T>) new TypeAdapter<ZeroProfileData.ProfileRecord>() {
                @Override
                public void write(JsonWriter out, ZeroProfileData.ProfileRecord value) throws IOException {
                    if (value == null) {
                        out.nullValue();
                        return;
                    }
                    JsonElement tree = delegate.toJsonTree(value);
                    if (tree.isJsonObject()) {
                        JsonObject obj = tree.getAsJsonObject();
                        obj.remove("preservedUnknownFields");
                        if (value.preservedUnknownFields != null) {
                            for (Map.Entry<String, JsonElement> e : value.preservedUnknownFields.entrySet()) {
                                if (!obj.has(e.getKey()) && e.getValue() != null) {
                                    obj.add(e.getKey(), e.getValue());
                                }
                            }
                        }
                    }
                    elementAdapter.write(out, tree);
                }

                @Override
                public ZeroProfileData.ProfileRecord read(JsonReader in) throws IOException {
                    JsonElement tree = elementAdapter.read(in);
                    ZeroProfileData.ProfileRecord record = delegate.fromJsonTree(tree);
                    if (record != null && tree != null && tree.isJsonObject()) {
                        JsonObject serializedKnown = delegate.toJsonTree(record).getAsJsonObject();
                        for (Map.Entry<String, JsonElement> entry : tree.getAsJsonObject().entrySet()) {
                            String k = entry.getKey();
                            if (!"preservedUnknownFields".equals(k) && !serializedKnown.has(k)) {
                                record.preservedUnknownFields.put(k, entry.getValue().deepCopy());
                            }
                        }
                    }
                    return record;
                }
            };
        }
    }
}
