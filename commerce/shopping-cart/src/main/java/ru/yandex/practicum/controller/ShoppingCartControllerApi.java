package ru.yandex.practicum.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import ru.yandex.practicum.dto.ChangeProductQuantityRequest;
import ru.yandex.practicum.dto.ShoppingCartDto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Контракт HTTP-эндпоинтов контроллера корзины.
 * <p>
 * Описывает операции изменения корзины, не вошедшие в Feign-контракт
 * {@link ru.yandex.practicum.api.CartServiceApi}: добавление товаров
 * с проверкой на складе, деактивация корзины, удаление товаров
 * и изменение количества.
 * <p>
 * Общий префикс пути: {@code /api/v1/shopping-cart}.
 */
public interface ShoppingCartControllerApi {

    /**
     * Добавляет товары в корзину пользователя.
     * <p>
     * Перед сохранением состав корзины проверяется на складе.
     * Текущее содержимое корзины полностью заменяется переданным набором.
     *
     * @param username имя пользователя; не должно быть пустым (query-параметр)
     * @param products сопоставление «ID товара → количество» (тело запроса)
     * @return актуальное состояние корзины с HTTP-статусом 200
     * @throws ru.yandex.practicum.exception.NotAuthorizedUserException
     *         если имя пользователя пустое (401)
     * @throws ru.yandex.practicum.exception.CartNotActiveException
     *         если корзина деактивирована (403)
     *         — при недоступности сервиса склада (503) сработает
     *         глобальный обработчик FeignException
     */
    @PutMapping
    ResponseEntity<ShoppingCartDto> addToCart(
            @RequestParam("username") String username,
            @RequestBody Map<UUID, Long> products);

    /**
     * Деактивирует корзину пользователя.
     * <p>
     * После деактивации операции изменения корзины запрещены (403).
     *
     * @param username имя пользователя; не должно быть пустым (query-параметр)
     * @return пустой ответ с HTTP-статусом 200
     * @throws ru.yandex.practicum.exception.NotAuthorizedUserException
     *         если имя пользователя пустое (401)
     * @throws ru.yandex.practicum.exception.CartNotFoundException
     *         если корзины для пользователя нет (404)
     */
    @DeleteMapping
    ResponseEntity<Void> deactivateCart(@RequestParam("username") String username);

    /**
     * Удаляет перечисленные товары из корзины пользователя.
     * <p>
     * Если список товаров пуст или отсутствует, корзина не изменяется —
     * возвращается её текущее состояние.
     *
     * @param username имя пользователя; не должно быть пустым (query-параметр)
     * @param request  список ID товаров для удаления (тело запроса); может быть пустым
     * @return актуальное состояние корзины с HTTP-статусом 200
     * @throws ru.yandex.practicum.exception.NotAuthorizedUserException
     *         если имя пользователя пустое (401)
     * @throws ru.yandex.practicum.exception.CartNotActiveException
     *         если корзина деактивирована (403)
     * @throws ru.yandex.practicum.exception.NoProductsInShoppingCartException
     *         если хотя бы один товар из списка отсутствует в корзине (400)
     */
    @PostMapping("/remove")
    ResponseEntity<ShoppingCartDto> removeProducts(
            @RequestParam String username,
            @RequestBody List<UUID> request);

    /**
     * Изменяет количество указанного товара в корзине.
     * <p>
     * Количество задаётся итоговым значением. При {@code newQuantity == 0}
     * товар удаляется из корзины.
     *
     * @param username имя пользователя; не должно быть пустым (query-параметр)
     * @param request  тело запроса: ID товара и новое количество
     * @return актуальное состояние корзины с HTTP-статусом 200
     * @throws ru.yandex.practicum.exception.NotAuthorizedUserException
     *         если имя пользователя пустое (401)
     * @throws IllegalArgumentException
     *         если количество отрицательное
     * @throws ru.yandex.practicum.exception.CartNotActiveException
     *         если корзина деактивирована (403)
     * @throws ru.yandex.practicum.exception.NoProductsInShoppingCartException
     *         если товара нет в корзине (400)
     */
    @PostMapping("/change-quantity")
    ResponseEntity<ShoppingCartDto> changeQuantity(
            @RequestParam("username") String username,
            @RequestBody ChangeProductQuantityRequest request);
}
