package ru.yandex.practicum.dto;

import java.util.EnumSet;
import java.util.Map;

public enum OrderStatus {
    NEW(false, false),
    ON_PAYMENT(true, true),
    ON_DELIVERY(true, false),
    DONE(true, false),
    DELIVERED(false, false),
    ASSEMBLED(true, false),
    PAID(true, false),
    COMPLETED(false, false),
    DELIVERY_FAILED(true, false),
    ASSEMBLY_FAILED(true, false),
    PAYMENT_FAILED(true, false),
    PRODUCT_RETURNED(false, false),
    CANCELED(false, false);

    private final boolean canReturn;
    private final boolean canPay;

    OrderStatus(boolean canReturn, boolean canPay) {
        this.canReturn = canReturn;
        this.canPay = canPay;
    }

    public boolean canReturn() {
        return canReturn;
    }

    public boolean canPay() {
        return canPay;
    }

    /**
     * Все допустимые переходы статусов — единое место хранения правил.
     * Переход возможен только если целевой статус есть в наборе текущего.
     */
    private static final Map<OrderStatus, EnumSet<OrderStatus>> ALLOWED_TRANSITIONS = Map.ofEntries(
            Map.entry(NEW, EnumSet.of(ASSEMBLED, ASSEMBLY_FAILED, PAYMENT_FAILED)),
            Map.entry(ASSEMBLED, EnumSet.of(ON_PAYMENT, ON_DELIVERY, ASSEMBLY_FAILED, PRODUCT_RETURNED, CANCELED)),
            Map.entry(ON_PAYMENT, EnumSet.of(PAID, PAYMENT_FAILED, NEW, PRODUCT_RETURNED, CANCELED)),
            Map.entry(PAID, EnumSet.of(ASSEMBLED, NEW, PRODUCT_RETURNED, CANCELED)),
            Map.entry(ON_DELIVERY, EnumSet.of(COMPLETED, DELIVERY_FAILED, PRODUCT_RETURNED, CANCELED)),
            Map.entry(DONE, EnumSet.of(PRODUCT_RETURNED, CANCELED)),
            Map.entry(DELIVERED, EnumSet.noneOf(OrderStatus.class)),
            Map.entry(DELIVERY_FAILED, EnumSet.of(PRODUCT_RETURNED, CANCELED)),
            Map.entry(ASSEMBLY_FAILED, EnumSet.of(PRODUCT_RETURNED, CANCELED)),
            Map.entry(PAYMENT_FAILED, EnumSet.of(NEW, PRODUCT_RETURNED, CANCELED)),
            Map.entry(PRODUCT_RETURNED, EnumSet.noneOf(OrderStatus.class)),
            Map.entry(COMPLETED, EnumSet.noneOf(OrderStatus.class)),
            Map.entry(CANCELED, EnumSet.noneOf(OrderStatus.class))
    );

    public boolean canTransitionTo(OrderStatus target) {
        if (target == null) {
            return false;
        }
        EnumSet<OrderStatus> allowed = ALLOWED_TRANSITIONS.get(this);
        return allowed != null && allowed.contains(target);
    }

    public static OrderStatus fromString(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Значение не может быть пустым");
        }

        try {
            return valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Неверное значение: '" + value + "'.",
                    e
            );
        }
    }
}
