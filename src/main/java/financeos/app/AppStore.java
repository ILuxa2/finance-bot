package financeos.app;

import financeos.cloud.ObjectStorageStateStore;
import java.util.Optional;
import java.util.function.Function;

/** Dedicated app-v1 namespace; no access to the bot's financial state keys. */
public interface AppStore {
    record Value(byte[] bytes, String revision) {
        public Value { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }
    Optional<Value> load(String key) throws Exception;
    boolean save(String key, String revision, byte[] value) throws Exception;

    static AppStore objects(Function<String, ObjectStorageStateStore> factory) {
        return new AppStore() {
            private String scoped(String key) {
                if (!key.matches("(?:grants/[0-9a-f]{64}|test-budgets/qa-shared)\\.json"))
                    throw new IllegalArgumentException("Invalid app storage key");
                return "app-v1/" + key;
            }
            public Optional<Value> load(String key) throws Exception {
                return factory.apply(scoped(key)).load().map(v -> new Value(v.bytes(), v.etag()));
            }
            public boolean save(String key, String revision, byte[] value) throws Exception {
                return factory.apply(scoped(key)).save(revision, value);
            }
        };
    }
}
