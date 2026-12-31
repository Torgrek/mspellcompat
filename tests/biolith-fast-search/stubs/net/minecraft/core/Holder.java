package net.minecraft.core;

import java.util.Optional;

public interface Holder<T> {
    Optional<Object> unwrapKey();

    final class Reference<T> implements Holder<T> {
        private final Object key;
        private final T value;

        public Reference(Object key, T value) {
            this.key = key;
            this.value = value;
        }

        public Object key() {
            return key;
        }

        public T value() {
            return value;
        }

        @Override
        public Optional<Object> unwrapKey() {
            return Optional.of(key);
        }
    }
}
