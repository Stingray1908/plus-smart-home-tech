package ru.yandex.practicum.service;

import org.springframework.data.domain.Page;
import ru.yandex.practicum.dto.ProductDto;
import ru.yandex.practicum.enums.ProductCategory;
import ru.yandex.practicum.enums.QuantityState;

import java.util.List;
import java.util.UUID;

/**
 * Контракт сервиса товаров (shopping-store).
 * <p>
 * Отвечает за управление каталогом товаров: создание, обновление,
 * поиск по категории с сортировкой и пагинацией, деактивацию товара
 * и изменение состояния его остатков на складе.
 */
public interface ProductService {

    /**
     * Создаёт новый товар в каталоге.
     *
     * @param dto данные нового товара
     * @return сохранённый товар с присвоенным идентификатором
     */
    ProductDto createProduct(ProductDto dto);

    /**
     * Возвращает товар по идентификатору.
     *
     * @param productId идентификатор товара
     * @return данные товара
     * @throws ru.yandex.practicum.exception.ProductNotFoundException
     *         если товар с таким идентификатором не найден (404)
     */
    ProductDto findById(UUID productId);

    /**
     * Возвращает товары по списку идентификаторов.
     * <p>
     * Товары, отсутствующие в каталоге, в результат не попадают.
     *
     * @param ids список идентификаторов товаров
     * @return список найденных товаров
     */
    List<ProductDto> getProductsByIds(List<UUID> ids);

    /**
     * Возвращает страницу товаров указанной категории.
     *
     * @param category категория товаров; разбирается методом
     *                 {@link ProductCategory#fromString(String)}
     * @param page     номер страницы (с нуля)
     * @param size     размер страницы
     * @param sort     параметр сортировки в формате
     *                 {@code "поле,ASC"} или {@code "поле,DESC"};
     *                 может быть пустым или отсутствовать — тогда сортировка не применяется
     * @return страница товаров выбранной категории
     */
    Page<ProductDto> getProductsByCategory(String category, int page, int size, String sort);

    /**
     * Обновляет товар в каталоге.
     * <p>
     * Обновляются только те поля, которые переданы в DTO (не {@code null}) —
     * частичное обновление.
     *
     * @param dto данные товара с обязательным {@code productId}
     * @return обновлённый товар
     * @throws IllegalArgumentException если {@code productId} в DTO отсутствует
     * @throws ru.yandex.practicum.exception.ProductNotFoundException
     *         если товар с таким идентификатором не найден (404)
     */
    ProductDto updateProduct(ProductDto dto);

    /**
     * Деактивирует товар — переводит его в состояние {@code DEACTIVATE}.
     *
     * @param productId идентификатор товара
     * @return всегда {@code true}; успех подтверждается отсутствием исключения
     * @throws ru.yandex.practicum.exception.ProductNotFoundException
     *         если товар с таким идентификатором не найден (404)
     */
    boolean deactivateProduct(UUID productId);

    /**
     * Изменяет состояние остатков товара на складе
     * (например, ENOUGH, FEW, ENDED).
     *
     * @param productId     идентификатор товара
     * @param quantityState новое состояние остатков
     * @return всегда {@code true}; успех подтверждается отсутствием исключения
     * @throws ru.yandex.practicum.exception.ProductNotFoundException
     *         если товар с таким идентификатором не найден (404)
     */
    boolean setQuantityState(UUID productId, QuantityState quantityState);
}
