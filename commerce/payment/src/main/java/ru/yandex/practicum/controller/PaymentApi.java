package ru.yandex.practicum.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.dto.PaymentDto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Контракт REST API сервиса оплаты.
 * <p>
 * Интерфейс описывает внешние операции, доступные клиентам:
 * создание платежа, расчёт стоимости и эмуляция статусов оплаты.
 * Реализация делегирует бизнес‑логику в {@link ru.yandex.practicum.service.PaymentService}.
 * </p>
 */
@RequestMapping("/api/v1/payment")
public interface PaymentApi {

    /**
     * Создаёт платёж для заказа.
     * <p>
     * Выполняет расчёт полной стоимости (товары + НДС 10% + доставка),
     * сохраняет запись в БД со статусом {@code PENDING} и возвращает DTO платежа.
     * </p>
     *
     * @param request данные заказа: список товаров, адрес, способ доставки и т.п.
     * @return {@link PaymentDto} с идентификатором платежа и рассчитанной суммой
     * @throws IllegalArgumentException если корзина пуста или отсутствуют обязательные поля
     * @throws IllegalStateException    если не удалось получить цены товаров из внешнего сервиса
     */
    @PostMapping
    PaymentDto createPayment(@RequestBody OrderDto request);

    /**
     * Рассчитывает полную стоимость заказа.
     * <p>
     * Формула: сумма товаров + НДС (10%) от суммы товаров + стоимость доставки.
     * Используется для отображения итоговой суммы перед оплатой.
     * </p>
     *
     * @param orderDto данные заказа
     * @return итоговая стоимость заказа в виде {@link BigDecimal}
     */
    @PostMapping("/totalCost")
    BigDecimal calculateTotalCost(@RequestBody OrderDto orderDto);

    /**
     * Рассчитывает только стоимость товаров в заказе (без доставки и налогов).
     * <p>
     * Предназначен для отображения в UI промежуточных сумм до применения скидок,
     * доставки и НДС.
     * </p>
     *
     * @param orderDto данные заказа
     * @return стоимость товаров без доставки и налогов в виде {@link BigDecimal}
     */
    @PostMapping("/productCost")
    BigDecimal calculateProductCost(@RequestBody OrderDto orderDto);

    /**
     * Эмулирует успешную оплату от платёжного шлюза.
     * <p>
     * Логика:
     * - найти платёж по идентификатору;
     * - установить статус {@code SUCCESS};
     * - уведомить сервис заказов через Feign‑клиент.
     * Если уведомление сервису заказов не удаётся, выбрасывается {@link IllegalStateException}.
     * </p>
     *
     * @param paymentId идентификатор платежа
     * @return обновлённый {@link PaymentDto} со статусом {@code SUCCESS}
     * @throws IllegalArgumentException если платёж не найден
     * @throws IllegalStateException    если сервис заказов недоступен
     */
    @PostMapping("/refund")
    PaymentDto simulateSuccessPayment(@RequestBody UUID paymentId);

    /**
     * Эмулирует отказ в оплате от платёжного шлюза.
     * <p>
     * Логика:
     * - найти платёж по идентификатору;
     * - установить статус {@code FAILED};
     * - уведомить сервис заказов через Feign‑клиент.
     * Если уведомление сервису заказов не удаётся, выбрасывается {@link IllegalStateException}.
     * </p>
     *
     * @param paymentId идентификатор платежа
     * @return обновлённый {@link PaymentDto} со статусом {@code FAILED}
     * @throws IllegalArgumentException если платёж не найден
     * @throws IllegalStateException    если сервис заказов недоступен
     */
    @PostMapping("/failed")
    PaymentDto simulateFailedPayment(@RequestBody UUID paymentId);
}
