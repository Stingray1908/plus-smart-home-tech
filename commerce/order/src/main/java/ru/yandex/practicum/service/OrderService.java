package ru.yandex.practicum.service;

import ru.yandex.practicum.dto.CreateNewOrderRequest;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.dto.ProductReturnRequest;

import java.util.List;
import java.util.UUID;

/**
 * API управления заказами.
 * <p>
 * Отвечает за полный жизненный цикл заказа: создание, расчёт стоимостей,
 * возвраты и смену статусов (сборка, доставка, оплата, завершение).
 * Все методы, изменяющие состояние заказа, выполняются в транзакции.
 * </p>
 *
 * <h3>Статусная модель и правила переходов</h3>
 * <ul>
 *     <li>Финальные статусы: {@code PAID}, {@code DELIVERED}, {@code COMPLETED},
 *         {@code CANCELED} — из них нельзя перейти в промежуточные.</li>
 *     <li>Все переходы проходят через машину состояний {@code OrderStatusService}.
 *         Запрещённые переходы вызывают {@code IllegalStateException}.</li>
 *     <li>Методы‑колбэки (оплата, доставка) должны быть идемпотентными: повторный вызов
 *         при уже установленном финальном статусе не должен вызывать ошибку.</li>
 * </ul>
 *
 * <h3>Расчёты и точность</h3>
 * <ul>
 *     <li>Финансовые расчёты используют {@code BigDecimal} со scale=2 и
 *         округлением {@code RoundingMode.HALF_UP}.</li>
 * </ul>
 */
public interface OrderService {

    /**
     * Оплата заказа.
     * <p>
     * Возможна только для заказа в статусе {@link ru.yandex.practicum.dto.OrderStatus#ASSEMBLED},
     * при условии, что рассчитаны стоимость доставки и полная стоимость заказа.
     * При успехе заказ получает {@code paymentId} и переходит в статус {@code ON_PAYMENT}.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа с {@code paymentId} и статусом {@code ON_PAYMENT}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalStateException если статус не ASSEMBLED
     * @throws ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException
     *         если не рассчитана стоимость доставки или полная стоимость
     */
    OrderDto payOrder(UUID orderId);

    /**
     * Создание нового заказа.
     * <p>
     * Оркестрирует: проверку корзины, бронирование товаров на складе, сохранение заказа,
     * расчёт стоимости товаров, создание доставки, расчёт стоимости доставки и запуск оплаты.
     * При сбое любого шага транзакция откатывается, заказ не создаётся.
     * Запросы к внешним сервисам не компенсируются автоматически.
     * </p>
     *
     * @param request запрос на создание заказа (корзина и адрес доставки)
     * @return созданный заказ в статусе {@code NEW} с рассчитанными ценами
     * @throws IllegalArgumentException если корзина пуста или не указан адрес доставки
     * @throws IllegalStateException если любой из внешних сервисов вернул ошибку
     */
    OrderDto createOrder(CreateNewOrderRequest request);

    /**
     * Возвращает постраничный список заказов пользователя.
     * <p>
     * Список отсортирован по дате создания (сначала новые). Если у пользователя
     * нет корзины или заказов — возвращается пустой список.
     * </p>
     *
     * @param username имя пользователя; не должно быть пустым
     * @param page номер страницы (с нуля)
     * @param size размер страницы
     * @return список DTO заказов пользователя; пустой список, если заказов нет
     * @throws ru.yandex.practicum.exception.NotAuthorizedUserException если {@code username} пуст
     */
    List<OrderDto> getOrdersByUsername(String username, int page, int size);

    /**
     * Возврат товаров из заказа.
     * <p>
     * Уменьшает количество товаров в позициях заказа и возвращает их на склад
     * (кроме случая {@code ASSEMBLY_FAILED}). При полном возврате всех позиций
     * заказ переходит в {@code CANCELED}, при частичном — в {@code PRODUCT_RETURNED}.
     * Стоимость заказа пересчитывается с точностью до 2 знаков.
     * </p>
     *
     * @param request запрос на возврат: идентификатор заказа и карта {@code productId -> количество}
     * @return обновлённый заказ с пересчитанными суммами и статусом
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalArgumentException если список пуст, товар не найден в заказе
     *                                  или запрашивается возврат большего количества, чем есть
     * @throws IllegalStateException если статус заказа не допускает возврат
     */
    OrderDto returnOrder(ProductReturnRequest request);

    /**
     * Расчёт стоимости доставки.
     * <p>
     * Вызывает сервис доставки с параметрами заказа (вес, объём, хрупкость).
     * Результат округляется до 2 знаков и сохраняется в {@code deliveryPrice}.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа с рассчитанной стоимостью доставки
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalArgumentException если у заказа не заполнены вес и объём
     * @throws IllegalStateException если сервис доставки недоступен
     */
    OrderDto calculateDelivery(UUID orderId);

    /**
     * Расчёт итоговой стоимости заказа (товары + доставка).
     * <p>
     * Требует предварительно рассчитанной стоимости доставки (>0). Результат
     * округляется до 2 знаков и сохраняется в {@code totalPrice}.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа с рассчитанной итоговой стоимостью
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException
     *         если стоимость доставки не рассчитана или ≤ 0
     * @throws IllegalStateException если сервис оплаты вернул ошибку
     */
    OrderDto calculateTotal(UUID orderId);

    /**
     * Помечает заказ как собранный.
     * <p>
     * Допустимо только для заказа в статусе {@code NEW}. Вызывает сборку на складе,
     * обновляет физические параметры заказа и переводит его в {@code ASSEMBLED}.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code ASSEMBLED}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalStateException если статус не {@code NEW}, в заказе нет товаров
     *                               или склад не вернул данные о бронировании
     */
    OrderDto markAssembled(UUID orderId);

    /**
     * Отменяет сборку заказа, переводя его в {@code ASSEMBLY_FAILED}.
     * <p>
     * Если статус был {@code NEW} — статус меняется сразу.
     * Если статус был {@code ASSEMBLED} — все товары возвращаются на склад.
     * При недоступности склада статус не меняется, чтобы не потерять бронь.
     * Физические параметры заказа обнуляются (вес и объём = 0, хрупкость = false).
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code ASSEMBLY_FAILED}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalStateException если текущий статус не {@code NEW} и не {@code ASSEMBLED},
     *                               либо склад недоступен и невозможно откатить бронь
     */
    OrderDto markAssemblyFailed(UUID orderId);

    /**
     * Помечает заказ как доставленный (статус {@code DELIVERED}).
     * <p>
     * Callback сервиса доставки. Смена статуса проходит через машину состояний
     * {@code OrderStatusService}. Метод должен быть идемпотентным: повторный вызов
     * из статуса {@code DELIVERED} не должен вызывать ошибку.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code DELIVERED}
     * @throws IllegalArgumentException если {@code orderId} равен {@code null}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalStateException если переход в {@code DELIVERED} запрещён текущим статусом
     */
    OrderDto markDelivered(UUID orderId);

    /**
     * Помечает заказ как не доставленный (статус {@code DELIVERY_FAILED}).
     * <p>
     * Callback сервиса доставки. Смена статуса проходит через машину состояний
     * {@code OrderStatusService}. Метод должен быть идемпотентным.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code DELIVERY_FAILED}
     * @throws IllegalArgumentException если {@code orderId} равен {@code null}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalStateException если переход в {@code DELIVERY_FAILED} запрещён текущим статусом
     */
    OrderDto markDeliveryFailed(UUID orderId);

    /**
     * Помечает заказ как оплаченный (статус {@code PAID}).
     * <p>
     * Callback сервиса оплаты по эндпоинту {@code /payment} после успешного платежа.
     * Смена статуса проходит через машину состояний {@code OrderStatusService}.
     * Метод должен быть идемпотентным.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code PAID}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalStateException если переход в {@code PAID} запрещён текущим статусом
     */
    OrderDto markOrderPaymentAsPaid(UUID orderId);

    /**
     * Помечает заказ как неоплаченный: возвращает его в статус {@code NEW}.
     * <p>
     * Callback сервиса оплаты по эндпоинту {@code /payment/failed} при неуспешном платеже.
     * Заказ остаётся доступен для повторной оплаты. Смена статуса проходит
     * через машину состояний {@code OrderStatusService}. Метод должен быть идемпотентным.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code NEW}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalStateException если переход в {@code NEW} запрещён текущим статусом
     */
    OrderDto markOrderPaymentAsFailed(UUID orderId);

    /**
     * Завершает заказ (статус {@code COMPLETED}).
     * <p>
     * Финальная точка жизненного цикла. Смена статуса проходит через машину
     * состояний {@code OrderStatusService}. Метод должен быть идемпотентным.
     * </p>
     *
     * @param orderId идентификатор заказа
     * @return DTO заказа со статусом {@code COMPLETED}
     * @throws IllegalArgumentException если {@code orderId} равен {@code null}
     * @throws ru.yandex.practicum.exception.NoOrderFoundException если заказ не найден
     * @throws IllegalStateException если переход в {@code COMPLETED} запрещён текущим статусом
     */
    OrderDto markCompleted(UUID orderId);
}
