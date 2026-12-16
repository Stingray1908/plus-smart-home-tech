package ru.yandex.practicum.api;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import ru.yandex.practicum.dto.ProductDto;

import java.util.List;
import java.util.UUID;

/**
 * Feign-контракт сервиса магазина (shopping-store).
 * <p>
 * Используется другими сервисами (например, shopping-cart, order)
 * для получения информации о товарах по HTTP.
 * Эндпоинты соответствуют контроллеру {@code ShoppingStoreController},
 * путь: {@code /api/v1/shopping-store}.
 */
@FeignClient(name = "shopping-store", path = "/api/v1/shopping-store")
public interface StoreServiceApi {

    /**
     * Возвращает товар по идентификатору.
     *
     * @param productId идентификатор товара (path-параметр)
         * @return данные товара с HTTP-статусом 200
     *         если товар с таким идентификатором не найден (404) —
     *         на стороне клиента обрабатывается глобальным
     *         обработчиком {@code FeignException}
     */
    @GetMapping("/{productId}")
    ResponseEntity<ProductDto> getProductById(@PathVariable UUID productId);

    /**
     * Возвращает товары по списку идентификаторов.
     * <p>
     * Товары, отсутствующие в каталоге, в результат не попадают.
     *
     * @param ids список идентификаторов товаров (query-параметр)
     * @return список найденных товаров
     */
    @GetMapping("/products/batch")
    List<ProductDto> getProductsByIds(@RequestParam List<UUID> ids);
}
