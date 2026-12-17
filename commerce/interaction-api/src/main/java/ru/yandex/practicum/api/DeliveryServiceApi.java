package ru.yandex.practicum.api;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import ru.yandex.practicum.dto.DeliveryDto;
import ru.yandex.practicum.dto.OrderDto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Контракт сервиса доставки (delivery-service).
 * <p>
 * Все операции с заказом требуют валидный {@code orderId}. По одному {@code orderId}
 * должна существовать ровно одна доставка: если её нет — ошибка 404, если больше одной — 500.
 * </p>
 * <h3>Статусная модель:</h3>
 * <ul>
 *     <li>Финальные статусы: {@code DELIVERED}, {@code CANCELLED}, {@code FAILED} —
 *         обратно в промежуточные не переводятся.</li>
 *     <li>Повторный перевод в тот же финальный статус не считается ошибкой (идемпотентность).</li>
 * </ul>
 * <p>
 * При ошибке взаимодействия с order-service или warehouse-service ошибка пробрасывается
 * вызывающей стороне (HTTP 5xx), а не глушится: локальный статус доставки может быть
 * уже изменён, и разрыв распределённой цепочки должен быть виден.
 * </p>
 */
@FeignClient(name = "delivery", path = "/api/v1/delivery")
public interface DeliveryServiceApi {

    /**
     * Создаёт новую доставку или обновляет существующую.
     * <p>
     * Если {@code deliveryId} не задан — создаётся новая запись (ID присваивает БД),
     * иначе обновляется существующая; при отсутствии записи с таким ID — 400.
     * Поле {@code orderId} обязательно. Статус {@code deliveryState} перезаписывается,
     * только если передан (не null).
     * </p>
     *
     * @param dto данные доставки
     * @return сохранённая доставка с актуальным ID
     */
    @PutMapping
    ResponseEntity<DeliveryDto> createOrUpdateDelivery(@RequestBody DeliveryDto dto);

    /**
     * Рассчитывает стоимость доставки заказа.
     * <p>
     * Для расчёта должна существовать доставка, связанная с этим заказом — иначе 404.
     * Учитываются: множитель склада (адрес), хрупкость (×1.2), вес (0.3 за кг),
     * объём (0.2 за м³) и совпадение улиц склада и клиента (×1.2 при разных).
     * </p>
     *
     * @param dto заказ с данными для расчёта (вес, объём, хрупкость)
     * @return стоимость доставки; всегда 2 знака после запятой (округление HALF_UP)
     */
    @PostMapping("/cost")
    ResponseEntity<BigDecimal> calculateDeliveryCost(@RequestBody OrderDto dto);

    /**
     * Фиксирует успешную доставку: переводит доставку в {@code DELIVERED}
     * и уведомляет order-service (статус заказа DELIVERED).
     * <p>Если доставка уже в {@code DELIVERED} — состояние не меняется,
     * но уведомление order-service всё равно выполняется.</p>
     *
     * @param orderId ID заказа
     * @return актуальное состояние доставки
     */
    @PostMapping("/successful")
    ResponseEntity<DeliveryDto> markDeliverySuccessful(@RequestBody UUID orderId);

    /**
     * Фиксирует забор заказа со склада: переводит доставку в {@code IN_PROGRESS}
     * (только если статус не финальный), затем переводит заказ в {@code ASSEMBLED}
     * и связывает заказ с доставкой на складе.
     * <p>Внешние вызовы (order-service, warehouse-service) выполняются даже при
     * финальном статусе — повторный вызов доводит цепочку до согласованности.</p>
     *
     * @param orderId ID заказа
     * @return актуальное состояние доставки
     */
    @PostMapping("/picked")
    ResponseEntity<DeliveryDto> markDeliveryPicked(@RequestBody UUID orderId);

    /**
     * Фиксирует неудачную доставку: переводит доставку в {@code FAILED}
     * и уведомляет order-service (статус заказа DELIVERY_FAILED).
     * <p>Если доставка уже в {@code FAILED} — состояние не меняется,
     * но уведомление order-service всё равно выполняется.</p>
     *
     * @param orderId ID заказа
     * @return актуальное состояние доставки
     */
    @PostMapping("/failed")
    ResponseEntity<DeliveryDto> markDeliveryFailed(@RequestBody UUID orderId);
}
