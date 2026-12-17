package ru.yandex.practicum.api;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import ru.yandex.practicum.dto.ShoppingCartDto;

/**
 * Feign-контракт сервиса корзины (shopping-cart).
 * <p>
 * Используется другими сервисами (например, order) для работы с корзиной
 * пользователя по HTTP. Эндпоинты соответствуют контроллеру
 * {@code ShoppingCartController}, путь: {@code /api/v1/shopping-cart}.
 */
@FeignClient(name = "shopping-cart")
public interface CartServiceApi {

    /**
     * Возвращает текущее состояние корзины пользователя.
     * <p>
     * Если корзины у пользователя ещё нет, она создаётся пустой.
     *
     * @param username имя пользователя, чья корзина запрашивается;
     *                 не должно быть пустым
     * @return текущее состояние корзины с HTTP-статусом 200
     *         если имя пользователя пустое (401)
     */
    @GetMapping
    ResponseEntity<ShoppingCartDto> getShoppingCart(@RequestParam("username") String username);
}
