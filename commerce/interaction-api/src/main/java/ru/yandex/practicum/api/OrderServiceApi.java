package ru.yandex.practicum.api;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import ru.yandex.practicum.dto.CreateNewOrderRequest;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.dto.ProductReturnRequest;
import ru.yandex.practicum.exception.NoOrderFoundException;
import ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException;

import java.util.UUID;

/**
 * Контракт сервиса заказов (order-service).
 * <p>
 * Базовое API: {@code /api/v1/order}. Все операции, меняющие состояние заказа,
 * используют машину состояний с разрешёнными переходами.
 * </p>
 *
 * <h3>Статусная модель и переходы</h3>
 * <ul>
 *     <li>Финальные статусы: {@code PAID}, {@code DELIVERED}, {@code COMPLETED},
 *         {@code CANCELED} — из них нельзя перейти в промежуточные.</li>
 *     <li>Идемпотентность: повторный вызов метода, который уже привёл к финальному статусу,
 *         не вызывает ошибку и не меняет состояние дополнительно.</li>
 *     <li>Запрещённые переходы выбрасывают {@code IllegalStateException}.</li>
 * </ul>
 *
 * <h3>Параметры и форматы</h3>
 * <ul>
 *     <li>{@code UUID} во всех эндпоинтах передаётся в теле запроса как JSON-строка.</li>
 *     <li>Расчёты стоимости используют {@code BigDecimal} с округлением {@code HALF_UP}
 *         и масштабом 2 знака.</li>
 * </ul>
 *
 * <h3>Обработка ошибок</h3>
 * <ul>
 *     <li>Отсутствие заказа: {@code NoOrderFoundException} → HTTP 404.</li>
 *     <li>Некорректный статус/переход: {@code IllegalStateException} → HTTP 400/409.</li>
 *     <li>Сбои внешних сервисов (склад, доставка, оплата): {@code IllegalStateException} → HTTP 503.</li>
 * </ul>
 */
@FeignClient(name = "order", path = "/api/v1/order")
public interface OrderServiceApi {

    /**
     * Создаёт новый заказ.
     * <p>
     * Оркестрирует полный процесс: резервирует товары на складе, создаёт доставку,
     * рассчитывает стоимости и запускает оплату. Возвращает заказ в статусе {@code NEW}
     * с рассчитанными суммами. При любой ошибке транзакция откатывается.
     * </p>
     *
     * @param request корзина пользователя и адрес доставки
     * @return созданный заказ в статусе {@code NEW} с рассчитанными стоимостями
     * @throws IllegalArgumentException при пустой корзине или отсутствии адреса
     * @throws IllegalStateException    при сбое любого из внешних сервисов
     */
    @PutMapping
    ResponseEntity<OrderDto> createNewOrder(@RequestBody CreateNewOrderRequest request);

    /**
     * Оформляет возврат товаров из заказа.
     * <p>
     * Уменьшает количество позиций в заказе и возвращает товары на склад,
     * если статус не {@code ASSEMBLY_FAILED}. При полном возврате заказ переходит
     * в {@code CANCELED}, при частичном — в {@code PRODUCT_RETURNED}.
     * </p>
     *
     * @param request идентификатор заказа и карта {@code productId -> количество}
     * @return обновлённый заказ с пересчитанными суммами и новым статусом
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalArgumentException если список товаров пуст, товар отсутствует
     *                                  или запрашивается возврат большего количества
     * @throws IllegalStateException если текущий статус заказа не допускает возврат
     */
    @PostMapping("/return")
    ResponseEntity<OrderDto> returnOrder(@RequestBody ProductReturnRequest request);

    /**
     * Callback: успешный платёж.
     * <p>
     * Переводит заказ в статус {@code PAID}. Идемпотентен: повторный вызов, если уже {@code PAID},
     * не вызывает ошибки.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ со статусом {@code PAID}
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalStateException  если переход в {@code PAID} запрещён текущим статусом
     */
    @PostMapping("/payment")
    ResponseEntity<OrderDto> markOrderPaymentAsPaid(@RequestBody UUID orderId);

    /**
     * Callback: неуспешный платёж.
     * <p>
     * Возвращает заказ в статус {@code NEW}. Идемпотентен.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ со статусом {@code NEW}
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalStateException  если переход запрещён текущим статусом
     */
    @PostMapping("/payment/failed")
    ResponseEntity<OrderDto> markOrderPaymentAsFailed(@RequestBody UUID orderId);

    /**
     * Callback: доставка выполнена.
     * <p>
     * Переводит заказ в статус {@code DELIVERED}. Идемпотентен.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ со статусом {@code DELIVERED}
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalStateException  если переход запрещён текущим статусом
     */
    @PostMapping("/delivery")
    ResponseEntity<OrderDto> handleDelivery(@RequestBody UUID orderId);

    /**
     * Callback: доставка не удалась.
     * <p>
     * Переводит заказ в статус {@code DELIVERY_FAILED}. Идемпотентен.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ со статусом {@code DELIVERY_FAILED}
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalStateException  если переход запрещён текущим статусом
     */
    @PostMapping("/delivery/failed")
    ResponseEntity<OrderDto> handleDeliveryFailed(@RequestBody UUID orderId);

    /**
     * Завершает заказ.
     * <p>
     * Переводит заказ в статус {@code COMPLETED}. Идемпотентен.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ со статусом {@code COMPLETED}
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalStateException  если переход запрещён текущим статусом
     */
    @PostMapping("/completed")
    ResponseEntity<OrderDto> handleOrderCompleted(@RequestBody UUID orderId);

    /**
     * Рассчитывает итоговую стоимость заказа (товары + доставка).
     * <p>
     * Требует, чтобы стоимость доставки была рассчитана заранее. Результат округляется
     * до 2 знаков по правилу {@code HALF_UP}.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ с заполненным {@code totalPrice}
     * @throws NoOrderFoundException             если заказ не найден
     * @throws NotEnoughInfoInOrderToCalculateException если стоимость доставки не рассчитана
     * @throws IllegalStateException              если сервис оплаты недоступен или вернул ошибку
     */
    @PostMapping("/calculate/total")
    ResponseEntity<OrderDto> handleCalculateTotal(@RequestBody UUID orderId);

    /**
     * Рассчитывает стоимость доставки.
     * <p>
     * Использует вес, объём и хрупкость заказа. Результат округляется до 2 знаков
     * по правилу {@code HALF_UP}.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ с рассчитанной стоимостью доставки
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalArgumentException если не заполнены вес и объём
     * @throws IllegalStateException      если сервис доставки недоступен
     */
    @PostMapping("/calculate/delivery")
    ResponseEntity<OrderDto> handleCalculateDelivery(@RequestBody UUID orderId);

    /**
     * Запускает сборку заказа на складе.
     * <p>
     * Допустимо только из статуса {@code NEW}. Обновляет физические параметры заказа
     * (вес, объём, хрупкость) из ответа склада и переводит заказ в {@code ASSEMBLED}.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ со статусом {@code ASSEMBLED}
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalStateException  если статус не {@code NEW} или склад вернул ошибку
     */
    @PostMapping("/assembly")
    ResponseEntity<OrderDto> handleAssembly(@RequestBody UUID orderId);

    /**
     * Отменяет сборку заказа.
     * <p>
     * Если статус {@code NEW} — просто перевод в {@code ASSEMBLY_FAILED}.
     * Если статус {@code ASSEMBLED} — возвращает товары на склад и затем переводит
     * заказ в {@code ASSEMBLY_FAILED}. Если склад недоступен — выбрасывается ошибка,
     * чтобы не потерять бронь.
     * </p>
     *
     * @param orderId идентификатор заказа в теле запроса
     * @return заказ со статусом {@code ASSEMBLY_FAILED}
     * @throws NoOrderFoundException если заказ не найден
     * @throws IllegalStateException  если статус недопустим или склад недоступен
     */
    @PostMapping("/assembly/failed")
    ResponseEntity<OrderDto> handleAssemblyFailed(@RequestBody UUID orderId);
}
