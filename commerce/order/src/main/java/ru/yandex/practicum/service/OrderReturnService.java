package ru.yandex.practicum.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mapper.OrderMapper;
import ru.yandex.practicum.api.WarehouseServiceApi;
import ru.yandex.practicum.dto.OrderStatus;
import ru.yandex.practicum.dto.ProductReturnRequest;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.entity.Order;
import ru.yandex.practicum.entity.OrderItem;
import ru.yandex.practicum.exception.NoOrderFoundException;
import ru.yandex.practicum.repository.OrderItemRepository;
import ru.yandex.practicum.repository.OrderRepository;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Возврат товара: валидация возвращаемых позиций, пересчёт стоимости,
 * возврат на склад и перевод заказа в PRODUCT_RETURNED или CANCELED.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderReturnService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final WarehouseServiceApi warehouseServiceApi;
    private final OrderStatusService statusService;
    private final OrderMapper orderMapper;

    @Transactional
    public OrderDto process(ProductReturnRequest request) {
        UUID orderId = request.getOrderId();
        Map<UUID, Long> productsToReturn = request.getProducts();

        if (productsToReturn == null || productsToReturn.isEmpty()) {
            throw new IllegalArgumentException("Список возвращаемых товаров не может быть пустым");
        }

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoOrderFoundException("Заказ не найден: " + orderId, 404));
        OrderStatus currentState = order.getState();

        if (!currentState.canReturn()) {
            throw new IllegalStateException("Возврат невозможен для заказа со статусом: " + currentState);
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        ReturnResult result = applyReturns(orderId, currentState, items, productsToReturn);

        if (!result.productsToReturnToWarehouse().isEmpty()) {
            log.info("Отправляем возврат товаров на склад для заказа {}", orderId);
            warehouseServiceApi.returnProducts(result.productsToReturnToWarehouse());
        } else {
            log.info("Склад не вызывается: статус ASSEMBLY_FAILED или товаров для возврата нет");
        }

        order.setProductPrice(result.newProductPrice());
        order.setTotalPrice(result.newProductPrice().add(order.getDeliveryPrice()));

        boolean allItemsReturned = items.stream().allMatch(i -> i.getQuantity() == 0);

        if (allItemsReturned) {
            statusService.transitionTo(order, OrderStatus.CANCELED);
            log.info("Все товары возвращены, переводим заказ {} в CANCELED", orderId);
        } else {
            statusService.transitionTo(order, OrderStatus.PRODUCT_RETURNED);
            log.info("Частичный возврат для заказа {}, статус PRODUCT_RETURNED", orderId);
        }

        orderRepository.save(order);
        orderItemRepository.saveAll(items);

        return orderMapper.toDto(order, items);
    }

    // ------------------------------------------------------------------
    // Вспомогательные методы
    // ------------------------------------------------------------------

    /**
     * Списывает возвращаемые количества, считает новую стоимость позиций
     * и собирает карту для возврата на склад.
     */
    private ReturnResult applyReturns(UUID orderId,
                                      OrderStatus currentState,
                                      List<OrderItem> items,
                                      Map<UUID, Long> productsToReturn) {
        Map<UUID, OrderItem> itemMap = items.stream()
                .collect(Collectors.toMap(OrderItem::getProductId, i -> i));

        BigDecimal newProductPrice = BigDecimal.ZERO;
        Map<UUID, Long> productsToReturnToWarehouse = new HashMap<>();

        for (var entry : productsToReturn.entrySet()) {
            UUID productId = entry.getKey();
            Long returnQty = entry.getValue();

            if (returnQty <= 0) continue;

            OrderItem item = itemMap.get(productId);
            if (item == null) {
                throw new IllegalArgumentException("Товар с ID " + productId + " отсутствует в заказе");
            }
            if (returnQty > item.getQuantity()) {
                throw new IllegalArgumentException(
                        "Нельзя вернуть " + returnQty + " шт. товара " + productId +
                                ", в заказе только " + item.getQuantity() + " шт."
                );
            }

            item.setQuantity(item.getQuantity() - returnQty);
            newProductPrice = newProductPrice
                    .add(item.getPriceAtMoment()
                            .multiply(new BigDecimal(item.getQuantity())));

            if (currentState != OrderStatus.ASSEMBLY_FAILED) {
                productsToReturnToWarehouse.put(productId, returnQty);
            }
        }

        return new ReturnResult(newProductPrice, productsToReturnToWarehouse);
    }

    /**
     * Итог пересчёта позиций после возврата.
     */
    private record ReturnResult(BigDecimal newProductPrice,
                                Map<UUID, Long> productsToReturnToWarehouse) {
    }
}
