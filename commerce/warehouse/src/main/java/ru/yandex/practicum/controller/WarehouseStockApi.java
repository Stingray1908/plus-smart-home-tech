package ru.yandex.practicum.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import ru.yandex.practicum.dto.AddProductToWarehouseRequest;
import ru.yandex.practicum.dto.NewProductInWarehouseRequest;

/**
 * Контракт пополнения склада: регистрация новых товаров
 * и увеличение остатков существующих.
 * <p>
 * Реализуется контроллером {@code WarehouseController} наравне
 * с {@link WarehouseServiceApi}.
 */
public interface WarehouseStockApi {

    /**
     * Регистрирует новый товар на складе с начальным остатком
     * и физическими параметрами (вес, объём, хрупкость).
     *
     * @param request данные нового товара
     * @return пустой ответ в случае успеха
     */
    @PutMapping
    ResponseEntity<Void> addProduct(@RequestBody NewProductInWarehouseRequest request);

    /**
     * Добавляет количество к остатку уже зарегистрированного товара.
     *
     * @param request идентификатор товара и добавляемое количество
     * @return пустой ответ в случае успеха
     */
    @PostMapping("/add")
    ResponseEntity<Void> addQuantity(@RequestBody AddProductToWarehouseRequest request);
}
