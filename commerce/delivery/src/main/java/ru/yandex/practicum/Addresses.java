package ru.yandex.practicum;

public enum Addresses {
    ADDRESS_1,
    ADDRESS_2;

    public static Addresses getAddress(String address) {
        try {
            return valueOf(address);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalStateException(String.format("неизвестный адрес склада %s", address));
        }
    }
}
