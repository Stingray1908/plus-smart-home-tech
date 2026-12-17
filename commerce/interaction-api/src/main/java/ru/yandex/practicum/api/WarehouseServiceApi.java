package ru.yandex.practicum.api;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import ru.yandex.practicum.dto.*;

import java.util.Map;
import java.util.UUID;

/**
 * Контракт сервиса склада для межсервисного взаимодействия.
 * <p>
 * Реализуется контроллером {@code WarehouseController} и используется
 * другими сервисами как Feign-клиент.
 */
@FeignClient(name = "warehouse", path = "/api/v1/warehouse/", fallback = WarehouseServiceApiFallback.class)
public interface WarehouseServiceApi {

    /**
     * Проверяет корзину покупателя на наличие товаров на складе
     * и рассчитывает параметры доставки: суммарный вес, объём
     * и признак хрупкости.
     *
     * @param cart корзина покупателя
     * @return рассчитанные параметры доставки
     */
    @PostMapping("/check")
    ResponseEntity<BookedProductsDto> check(@RequestBody ShoppingCartDto cart);

    /**
     * Собирает заказ: списывает товары со склада и создаёт бронирования
     * по позициям заказа.
     *
     * @param request идентификатор заказа и карта «товар → количество»
     * @return параметры доставки собранного заказа
     */
    @PostMapping("/assembly")
    ResponseEntity<BookedProductsDto> assembleOrder(@RequestBody AssemblyProductsForOrderRequest request);

    /**
     * Помечает заказ как отгруженный: привязывает к его бронированиям
     * идентификатор доставки. Остатки не изменяются.
     *
     * @param request идентификаторы заказа и доставки
     * @return пустой ответ в случае успеха
     */
    @PostMapping("/shipped")
    ResponseEntity<Void> markOrderShipped(@RequestBody ShippedToDeliveryRequest request);

    /**
     * Возвращает товары на склад после отмены заказа или возврата
     * покупателем. Товары с неположительным количеством игнорируются.
     *
     * @param products карта «идентификатор товара → количество к возврату»
     * @return пустой ответ в случае успеха; 400, если карта пуста
     */
    @PostMapping("/return")
    ResponseEntity<Void> returnProducts(@RequestBody Map<UUID, Long> products);

    /**
     * Возвращает адрес текущего склада.
     *
     * @return адрес склада
     */
    @GetMapping("/address")
    ResponseEntity<AddressDto> getAddress();
}
