package ru.yandex.practicum.service;

import ru.yandex.practicum.dto.DeliveryDto;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Внутренний контракт сервиса доставки.
 * <p>
 * Инвариант: на один {@code orderId} должна существовать ровно одна доставка.
 * Нарушение инварианта приводит к {@link IllegalStateException} (ошибка целостности данных).
 * </p>
 * <h3>Статусная модель:</h3>
 * <ul>
 *     <li>Финальные статусы: {@code DELIVERED}, {@code CANCELLED}, {@code FAILED} —
 *         обратно в промежуточные не переводятся.</li>
 *     <li>Повторный перевод в тот же финальный статус не считается ошибкой —
 *         возвращается текущее состояние (идемпотентность повторных вызовов).</li>
 * </ul>
 * <h3>Внешние вызовы:</h3>
 * Ошибки Feign-клиентов (order-service, warehouse-service) не глушатся:
 * после локального сохранения статуса исключение пробрасывается дальше,
 * чтобы вызывающая сторона знала, что распределённая цепочка разорвана.
 */
public interface DeliveryService {

    /**
     * Создаёт новую доставку или обновляет существующую.
     * <p>
     * Если {@code deliveryId} задан — обновляется запись из БД
     * (при отсутствии — IllegalArgumentException), иначе создаётся новая запись
     * (ID присваивает БД). Поле {@code orderId} обязательно.
     * Статус {@code deliveryState} перезаписывается, только если передан (не null).
     * </p>
     *
     * @param dto данные доставки
     * @return сохранённая доставка с актуальным ID
     */
    DeliveryDto saveDelivery(DeliveryDto dto);

    /**
     * Переводит доставку в {@code DELIVERED} и уведомляет order-service
     * (статус заказа DELIVERED).
     * <p>Если доставка уже в {@code DELIVERED} — состояние не меняется,
     * но уведомление order-service всё равно выполняется.</p>
     *
     * @param orderId ID заказа (обязателен)
     * @return актуальное состояние доставки
     * @throws NotEnoughInfoInOrderToCalculateException если доставка для заказа не найдена
     */
    DeliveryDto markDeliverySuccessful(UUID orderId);

    /**
     * Переводит доставку в {@code FAILED} и уведомляет order-service
     * (статус заказа DELIVERY_FAILED).
     * <p>Если доставка уже в {@code FAILED} — состояние не меняется,
     * но уведомление order-service всё равно выполняется.</p>
     *
     * @param orderId ID заказа (обязателен)
     * @return актуальное состояние доставки
     * @throws NotEnoughInfoInOrderToCalculateException если доставка для заказа не найдена
     */
    DeliveryDto markDeliveryFailed(UUID orderId);

    /**
     * Фиксирует забор заказа со склада: переводит доставку в {@code IN_PROGRESS}
     * (только если статус не финальный), затем переводит заказ в {@code ASSEMBLED}
     * и связывает заказ с доставкой на складе.
     * <p>Внешние вызовы (order-service, warehouse-service) выполняются даже при
     * финальном статусе — повторный вызов доводит цепочку до согласованности.</p>
     *
     * @param orderId ID заказа (обязателен)
     * @return актуальное состояние доставки
     * @throws NotEnoughInfoInOrderToCalculateException если доставка для заказа не найдена
     */
    DeliveryDto markDeliveryPicked(UUID orderId);

    /**
     * Рассчитывает стоимость доставки заказа.
     * <p>Формула и коэффициенты инкапсулированы в калькуляторе стоимости;
     * результат всегда с двумя знаками после запятой (округление HALF_UP).</p>
     *
     * @param orderDto заказ с данными для расчёта (вес, объём, хрупкость), {@code orderId} обязателен
     * @return стоимость доставки, scale = 2
     * @throws NotEnoughInfoInOrderToCalculateException если доставка для заказа не найдена
     */
    BigDecimal calculateCost(OrderDto orderDto);
}
