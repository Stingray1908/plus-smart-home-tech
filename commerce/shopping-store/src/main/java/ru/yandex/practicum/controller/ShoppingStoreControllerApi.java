package ru.yandex.practicum.controller;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import ru.yandex.practicum.dto.ProductDto;
import ru.yandex.practicum.enums.QuantityState;

import java.util.UUID;

/**
 * Контракт HTTP-эндпоинтов контроллера магазина, не входящих
 * в Feign-контракт {@link ru.yandex.practicum.api.StoreServiceApi}.
 * <p>
 * Описывает операции управления каталогом: создание и обновление товара,
 * получение каталога по категории с пагинацией и сортировкой,
 * деактивацию товара и изменение состояния его остатков на складе.
 * <p>
 * Общий префикс пути: {@code /api/v1/shopping-store}.
 */
public interface ShoppingStoreControllerApi {

    /**
     * Создаёт новый товар в каталоге.
     *
     * @param dto данные нового товара (тело запроса)
     * @return сохранённый товар с присвоенным идентификатором,
     *         HTTP-статус 200
     */
    @PutMapping
    ResponseEntity<ProductDto> createProduct(@RequestBody ProductDto dto);

    /**
     * Возвращает страницу товаров указанной категории.
     *
     * @param category категория товаров (query-параметр)
     * @param page     номер страницы, начиная с нуля (по умолчанию 0)
     * @param size     размер страницы (по умолчанию 20)
     * @param sort     сортировка в формате {@code "поле,ASC"} или
     *                 {@code "поле,DESC"}; может отсутствовать —
     *                 тогда сортировка не применяется
     * @return страница товаров выбранной категории, HTTP-статус 200
     */
    @GetMapping
    ResponseEntity<Page<ProductDto>> getProductsByCategory(
            @RequestParam String category,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String sort);

    /**
     * Обновляет товар в каталоге.
     * <p>
     * Обновляются только те поля, которые переданы в DTO (не {@code null}) —
     * частичное обновление. Поле {@code productId} обязательно.
     *
     * @param dto данные товара с обязательным {@code productId} (тело запроса)
     * @return обновлённый товар, HTTP-статус 200
     * @throws IllegalArgumentException если {@code productId} в DTO отсутствует
     * @throws ru.yandex.practicum.exception.ProductNotFoundException
     *         если товар с таким идентификатором не найден (404)
     */
    @PostMapping
    ResponseEntity<ProductDto> updateProduct(@RequestBody ProductDto dto);

    /**
     * Деактивирует товар — переводит его в состояние {@code DEACTIVATE}.
     * <p>
     * Товар остаётся в каталоге, но недоступен для покупки.
     *
     * @param productId идентификатор товара (тело запроса)
     * @return {@code true} при успешной деактивации, HTTP-статус 200;
     *         успех подтверждается отсутствием исключения
     * @throws ru.yandex.practicum.exception.ProductNotFoundException
     *         если товар с таким идентификатором не найден (404)
     */
    @PostMapping("/removeProductFromStore")
    ResponseEntity<Boolean> removeProductFromStore(@RequestBody UUID productId);

    /**
     * Изменяет состояние остатков товара на складе
     * (например, ENOUGH, FEW, ENDED).
     *
     * @param productId     идентификатор товара (query-параметр)
     * @param quantityState новое состояние остатков (query-параметр)
     * @return {@code true} при успешном изменении, HTTP-статус 200;
     *         успех подтверждается отсутствием исключения
     * @throws ru.yandex.practicum.exception.ProductNotFoundException
     *         если товар с таким идентификатором не найден (404)
     */
    @PostMapping("/quantityState")
    ResponseEntity<Boolean> setQuantityState(
            @RequestParam UUID productId,
            @RequestParam QuantityState quantityState);
}
