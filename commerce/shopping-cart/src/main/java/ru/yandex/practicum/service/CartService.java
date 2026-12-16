package ru.yandex.practicum.service;

import ru.yandex.practicum.dto.ShoppingCartDto;
import ru.yandex.practicum.exception.CartNotActiveException;
import ru.yandex.practicum.exception.CartNotFoundException;
import ru.yandex.practicum.exception.NoProductsInShoppingCartException;
import ru.yandex.practicum.exception.NotAuthorizedUserException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Контракт сервиса корзины покупателя.
 * <p>
 * Отвечает за управление товарами в корзине пользователя:
 * добавление (с проверкой наличия на складе), удаление,
 * изменение количества и просмотр текущего состояния корзины.
 * <p>
 * Правила идемпотентности: повторный вызов {@link #addToCart(String, Map)}
 * с тем же набором товаров приводит к одному и тому же состоянию корзины —
 * состав корзины полностью заменяется переданным набором товаров.
 */
public interface CartService {

    /**
     * Добавляет товары в корзину пользователя.
     * <p>
     * Перед сохранением состав корзины проверяется на складе
     * (доступность товара и резервирование). Текущее содержимое корзины
     * полностью заменяется переданным набором товаров.
     *
     * @param username имя пользователя, которому принадлежит корзина;
     *                 не должно быть пустым
     * @param products сопоставление «ID товара → количество»;
     *                 не должно быть пустым
     * @return актуальное состояние корзины после добавления товаров
     * @throws NotAuthorizedUserException        если имя пользователя пустое (401)
     * @throws CartNotActiveException            если корзина пользователя деактивирована (403)
     *                                          если сервис склада недоступен (503)
     */
    ShoppingCartDto addToCart(String username, Map<UUID, Long> products);

    /**
     * Деактивирует корзину пользователя.
     * <p>
     * После деактивации любые операции изменения корзины запрещены
     * до повторной активации.
     *
     * @param username имя пользователя, чья корзина деактивируется;
     *                 не должно быть пустым
     * @throws NotAuthorizedUserException если имя пользователя пустое (401)
     * @throws CartNotFoundException      если корзины для пользователя нет (404)
     */
    void deactivateCart(String username);

    /**
     * Удаляет перечисленные товары из корзины пользователя.
     * <p>
     * Если список товаров пуст или отсутствует, корзина не изменяется —
     * метод возвращает её текущее состояние.
     *
     * @param username   имя пользователя, чья корзина изменяется;
     *                   не должно быть пустым
     * @param productIds список ID товаров для удаления; может быть пустым
     * @return актуальное состояние корзины после удаления
     * @throws NotAuthorizedUserException          если имя пользователя пустое (401)
     * @throws CartNotActiveException              если корзина пользователя деактивирована (403)
     * @throws NoProductsInShoppingCartException   если хотя бы один товар
     *                                             из списка отсутствует в корзине (400)
     */
    ShoppingCartDto removeProductsFromCart(String username, List<UUID> productIds);

    /**
     * Изменяет количество указанного товара в корзине.
     * <p>
     * Количество задаётся итоговым значением: если в корзине несколько записей
     * одного товара, они заменяются одной записью с новым количеством.
     * При значении {@code newQuantity == 0} товар удаляется из корзины.
     *
     * @param username    имя пользователя, чья корзина изменяется;
     *                    не должно быть пустым
     * @param productId   ID товара, количество которого меняется
     * @param newQuantity новое количество товара; не может быть отрицательным
     * @return актуальное состояние корзины после изменения
     * @throws NotAuthorizedUserException        если имя пользователя пустое (401)
     * @throws IllegalArgumentException          если количество отрицательное
     * @throws CartNotActiveException            если корзина пользователя деактивирована (403)
     * @throws NoProductsInShoppingCartException если товара нет в корзине (400)
     */
    ShoppingCartDto changeQuantity(String username, UUID productId, long newQuantity);

    /**
     * Возвращает текущее состояние корзины пользователя.
     * <p>
     * Если корзины ещё нет, она создаётся пустой и возвращается.
     *
     * @param username имя пользователя, чья корзина запрашивается;
     *                 не должно быть пустым
     * @return текущее состояние корзины
     * @throws NotAuthorizedUserException если имя пользователя пустое (401)
     */
    ShoppingCartDto getShoppingCart(String username);
}
