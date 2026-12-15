package ru.yandex.practicum.service;

import ru.yandex.practicum.dto.CreateNewOrderRequest;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.dto.ProductReturnRequest;

import java.util.List;
import java.util.UUID;

/**
 * API управления заказами.
 * <p>
 * Отвечает за полный жизненный цикл заказа: создание с бронированием товаров
 * на складе и запуском оплаты, расчёт стоимостей, возврат товаров,
 * смену статусов (сборка, доставка, оплата, завершение) и получение
 * истории заказов пользователя.
 * <p>
 * Все методы, изменяющие состояние заказа, выполняются в транзакции
 * (см. аннотации на реализации).
 */
public interface OrderService {

    /**
     * Оплата заказа.
     * <p>
     * Заказ можно оплатить только в статусе {@link ru.yandex.practicum.dto.OrderStatus#ASSEMBLED},
     * при этом стоимость доставки и полная стоимость должны быть рассчитаны заранее.
     * При успешном ответе сервиса оплаты заказ получает {@code paymentId}
     * и переходит в статус {@code ON_PAYMENT}.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа с заполненными {@code paymentId} и статусом {@code ON_PAYMENT}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException               если заказ не найден
     * @throws IllegalStateException                                             если заказ не в статусе ASSEMBLED
     * @throws ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException
     *                                                                         если не рассчитана стоимость доставки или полная стоимость заказа
     * @throws IllegalStateException                                             если сервис оплаты вернул ошибку
     *                                                                         или не вернул {@code paymentId}
     */
    OrderDto payOrder(UUID orderId);

    /**
     * Создание нового заказа.
     * <p>
     * Последовательность шагов:
     * <ol>
     *     <li>проверка, что корзина не пуста;</li>
     *     <li>бронирование товаров на складе — из ответа берутся общий вес, объём и признак хрупкости;</li>
     *     <li>сохранение заказа в статусе {@code NEW} и его позиций;</li>
     *     <li>расчёт стоимости товаров через сервис оплаты;</li>
     *     <li>создание доставки и привязка {@code deliveryId} к заказу;</li>
     *     <li>расчёт стоимости доставки;</li>
     *     <li>запуск оплаты: получение {@code paymentId} и итоговой суммы.</li>
     * </ol>
     * При сбое любого шага транзакция откатывается, заказ не создаётся.
     *
     * @param request запрос на создание заказа (корзина пользователя и адрес доставки)
     * @return созданный заказ в статусе {@code NEW} с рассчитанными ценами
     * @throws IllegalArgumentException если корзина пуста или не указан адрес доставки
     * @throws IllegalStateException    если склад, сервис доставки или сервис оплаты
     *                                 вернули некорректный ответ
     */
    OrderDto createOrder(CreateNewOrderRequest request);

    /**
     * Возвращает постраничный список заказов пользователя,
     * отсортированный по дате создания (сначала новые).
     * <p>
     * Корзина пользователя запрашивается по имени через сервис корзины;
     * если у пользователя нет корзины — возвращается пустой список.
     *
     * @param username имя пользователя; не должно быть пустым
     * @param page     номер страницы (с нуля)
     * @param size     размер страницы
     * @return список DTO заказов пользователя; пустой список, если заказов нет
     * @throws ru.yandex.practicum.exception.NotAuthorizedUserException если {@code username} пуст
     */
    List<OrderDto> getOrdersByUsername(String username, int page, int size);

    /**
     * Возврат товаров из заказа.
     * <p>
     * Уменьшает количество товаров в позициях заказа и возвращает их на склад,
     * если статус заказа не {@code ASSEMBLY_FAILED} (в этом случае склад не вызывается).
     * Возвращаемое количество не может превышать количество в заказе.
     * <p>
     * Стоимость заказа пересчитывается с учётом остатков, а итоговая сумма —
     * как стоимость товаров плюс доставка. При полном возврате всех позиций
     * заказ переходит в статус {@code CANCELED}, при частичном — в {@code PRODUCT_RETURNED}.
     *
     * @param request запрос на возврат: идентификатор заказа и карта {@code productId -> количество}
     * @return обновлённый заказ с пересчитанными суммами и новым статусом
     * @throws IllegalArgumentException если список товаров пуст, товар отсутствует в заказе
     *                                 или возвращаемое количество больше количества в заказе
     * @throws IllegalStateException    если статус заказа не допускает возврат
     */
    OrderDto returnOrder(ProductReturnRequest request);

    /**
     * Рассчитывает стоимость доставки заказа.
     * <p>
     * Вызывает сервис доставки с весом, объёмом и признаком хрупкости заказа
     * и сохраняет полученную стоимость в {@code deliveryPrice}.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа с рассчитанной стоимостью доставки
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalArgumentException                         если у заказа не заполнены вес и объём
     * @throws IllegalStateException                            если сервис доставки недоступен
     *                                                         или вернул некорректный ответ
     */
    OrderDto calculateDelivery(UUID orderId);

    /**
     * Рассчитывает итоговую стоимость заказа (товары + доставка).
     * <p>
     * Требует, чтобы стоимость доставки была рассчитана заранее и была положительной.
     * Результат сохраняется в {@code totalPrice}.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа с рассчитанной итоговой стоимостью
     * @throws ru.yandex.practicum.exception.NoOrderFoundException               если заказ не найден
     * @throws ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException
     *                                                                          если стоимость доставки не рассчитана
     * @throws IllegalStateException                                          если сервис оплаты вернул ошибку
     * @throws IllegalArgumentException                                     если ответ сервиса оплаты пуст
     */
    OrderDto calculateTotal(UUID orderId);

    /**
     * Помечает заказ как собранный.
     * <p>
     * Допустимо только для заказа в статусе {@code NEW}. Вызывает сборку на складе,
     * обновляет физические параметры заказа (вес, объём, хрупкость) из ответа склада
     * и переводит заказ в статус {@code ASSEMBLED}.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code ASSEMBLED}
     * @throws IllegalArgumentException если заказ не найден
     * @throws IllegalStateException    если заказ не в статусе {@code NEW}, в нём нет товаров
     *                                 или склад не вернул данные о бронировании
     */
    OrderDto markAssembled(UUID orderId);

    /**
     * Отменяет сборку заказа, переводя его в статус {@code ASSEMBLY_FAILED}.
     * <p>
     * Если заказ был в статусе {@code NEW} — брони на складе не было, статус меняется сразу.
     * Если заказ был в статусе {@code ASSEMBLED} — все товары возвращаются на склад;
     * при недоступности склада статус не меняется, чтобы не потерять бронь.
     * Физические параметры заказа обнуляются (вес и объём = 0, хрупкость = false).
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code ASSEMBLY_FAILED}
     * @throws IllegalArgumentException если заказ не найден
     * @throws IllegalStateException    если текущий статус не {@code NEW} и не {@code ASSEMBLED},
     *                                 либо склад недоступен и невозможно откатить бронь
     */
    OrderDto markAssemblyFailed(UUID orderId);

    /**
     * Помечает заказ как доставленный (статус {@code DELIVERED}).
     * <p>
     * Смена статуса проходит через машину состояний {@code OrderStatusService}.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code DELIVERED}
     * @throws IllegalArgumentException если {@code orderId} равен {@code null}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     */
    OrderDto markDelivered(UUID orderId);

    /**
     * Помечает заказ как не доставленный (статус {@code DELIVERY_FAILED}).
     * <p>
     * Смена статуса проходит через машину состояний {@code OrderStatusService}.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code DELIVERY_FAILED}
     * @throws IllegalArgumentException если {@code orderId} равен {@code null}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     */
    OrderDto markDeliveryFailed(UUID orderId);

    /**
     * Помечает заказ как оплаченный (статус {@code PAID}).
     * <p>
     * Вызывается сервисом оплаты по callback-эндпоинту после успешного платежа.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code PAID}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     */
    OrderDto markOrderPaymentAsPaid(UUID orderId);

    /**
     * Помечает заказ как неоплаченный: возвращает его в статус {@code NEW}.
     * <p>
     * Вызывается сервисом оплаты по callback-эндпоинту при неуспешном платеже.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code NEW}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     */
    OrderDto markOrderPaymentAsFailed(UUID orderId);

    /**
     * Завершает заказ (статус {@code COMPLETED}).
     * <p>
     * Смена статуса проходит через машину состояний {@code OrderStatusService}.
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code COMPLETED}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     */
    OrderDto markCompleted(UUID orderId);
}
