package ru.yandex.practicum.service;

import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.dto.PaymentDto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * API сервиса оплаты.
 */
public interface PaymentService {

    /**
     * Рассчитывает только стоимость товаров в заказе.
     * Возвращает сумму товаров (totalPayment),
     * остальные поля (доставка, налоги) не рассчитываются на этом этапе.
     */
    BigDecimal calculateProducts(OrderDto dto);

    /**
     * Расчёт полной стоимости заказа: сумма товаров + НДС 10% + стоимость доставки.
     * Возвращает только итоговую сумму, как требует ТЗ.
     */
    BigDecimal calculateTotalCost(OrderDto orderDto);

    /**
     * Создание оплаты: расчёт полной стоимости,
     * сохранение в БД со статусом PENDING, формирование PaymentDto.
     */
    PaymentDto createPayment(OrderDto orderDto);

    /**
     * Помечает платёж успешным и уведомляет order-service.
     */
    PaymentDto markPaymentSuccess(UUID paymentId);

    /**
     * Помечает платёж проваленным и уведомляет order-service.
     */
    PaymentDto markPaymentFailed(UUID paymentId);
}
