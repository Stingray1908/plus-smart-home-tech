package ru.yandex.practicum.dto;

public enum DeliveryState {
    CREATED,
    IN_PROGRESS,
    DELIVERED,
    FAILED,
    CANCELLED;

    public boolean isFinal() {
        return this == DELIVERED || this == CANCELLED || this == FAILED;
    }
}
