package ru.yandex.practicum.service;

import ru.yandex.practicum.dto.*;
import ru.yandex.practicum.exception.ProductInShoppingCartLowQuantityInWarehouse;
import ru.yandex.practicum.exception.SpecifiedProductAlreadyInWarehouseException;

import java.util.Map;
import java.util.UUID;

/**
 * API склада: проверка корзины, сборка заказов, учёт остатков и возвратов.
 * <p>
 * Все операции с изменением остатков выполняются транзакционно —
 * см. аннотации на имплементации ({@code WarehouseServiceImpl}).
 */
public interface WarehouseService {

    /**
     * Проверяет, что товары из корзины есть на складе в нужном количестве,
     * и рассчитывает параметры доставки.
     * <p>
     * Остатки не изменяются — выполняется только проверка и расчёт.
     *
     * @param cart корзина покупателя: карта «идентификатор товара → количество»
     * @return рассчитанные параметры доставки: суммарный вес, суммарный объём,
     *         признак хрупкости хотя бы одного товара
     * @throws IllegalArgumentException                          если количество товара в корзине неположительное
     * @throws ProductInShoppingCartLowQuantityInWarehouse      если товара нет на складе или его остатка
     *                                                          недостаточно для заказа
     */
    BookedProductsDto checkCart(ShoppingCartDto cart);

    /**
     * Собирает заказ: списывает товары со склада и создаёт бронирования
     * по каждой позиции заказа.
     * <p>
     * Транзакция атомарна: либо списание и бронирования фиксируются вместе,
     * либо ни то, ни другое.
     *
     * @param request запрос на сборку: идентификатор заказа и карта
     *                «идентификатор товара → количество»
     * @return рассчитанные параметры доставки собранного заказа: суммарный вес,
     *         суммарный объём, признак хрупкости
     * @throws IllegalArgumentException                     если {@code orderId} равен {@code null}
     *                                                      или карта товаров пуста/равна {@code null}
     * @throws ProductInShoppingCartLowQuantityInWarehouse если товара нет на складе или его остатка
     *                                                     недостаточно; остатки при этом не списываются
     */
    BookedProductsDto assembleOrder(AssemblyProductsForOrderRequest request);

    /**
     * Регистрирует новый товар на складе с нулевым или указанным остатком.
     *
     * @param request данные нового товара: идентификатор, физические параметры,
     *                начальный остаток
     * @throws SpecifiedProductAlreadyInWarehouseException если товар с таким идентификатором
     *                                                     уже зарегистрирован на складе
     */
    void addProductToWarehouse(NewProductInWarehouseRequest request);

    /**
     * Отмечает заказ как отгруженный: привязывает к бронированиям заказа
     * идентификатор доставки.
     * <p>
     * Сам остаток не меняется — меняется только статус бронирований.
     *
     * @param orderId    идентификатор заказа
     * @param deliveryId идентификатор доставки, которой передан заказ
     * @throws IllegalArgumentException                      если {@code orderId} или {@code deliveryId} равны {@code null}
     * @throws ProductInShoppingCartLowQuantityInWarehouse   если по заказу не найдено ни одного бронирования
     */
    void markOrderAsShipped(UUID orderId, UUID deliveryId);

    /**
     * Возвращает адрес текущего склада.
     * <p>
     * Адрес выбирается случайно при старте приложения из списка допустимых
     * и одинаков для всех полей {@link AddressDto}.
     *
     * @return адрес склада
     */
    AddressDto getWarehouseAddress();

    /**
     * Добавляет количество к остатку уже зарегистрированного товара.
     *
     * @param productId идентификатор товара
     * @param quantity  добавляемое количество, строго больше нуля
     * @throws IllegalArgumentException                    если {@code quantity} равна {@code null} или не положительна
     * @throws ProductInShoppingCartLowQuantityInWarehouse если товар не зарегистрирован на складе
     */
    void addQuantityToWarehouse(UUID productId, Long quantity);

    /**
     * Возвращает товары на склад после отмены заказа или возврата покупателем.
     * <p>
     * Товары с нулевым или отрицательным количеством в карте игнорируются;
     * пустой или некорректный запрос не считается ошибкой — метод просто ничего
     * не делает.
     *
     * @param products карта «идентификатор товара → количество к возврату»
     * @throws IllegalArgumentException если товара из карты нет на складе
     */
    void returnProducts(Map<UUID, Long> products);
}
