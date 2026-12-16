package ru.yandex.practicum.mapper;

import org.springframework.stereotype.Component;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.entity.Order;
import ru.yandex.practicum.entity.OrderItem;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class OrderMapper {

    /** Позиции заказа из корзины (цена будет проставлена позже). */
    public List<OrderItem> toOrderItems(Order order, Map<UUID, Long> products) {
        return products.entrySet().stream()
                .map(entry -> OrderItem.builder()
                        .order(order)
                        .productId(entry.getKey())
                        .quantity(entry.getValue())
                        .priceAtMoment(BigDecimal.ZERO)
                        .build())
                .toList();
    }

    /** items → Map<productId, quantity>, позиции с нулевым количеством отфильтровываются. */
    public Map<UUID, Long> toProductsMap(List<OrderItem> items) {
        return items.stream()
                .filter(i -> i.getQuantity() > 0)
                .collect(Collectors.toMap(OrderItem::getProductId, OrderItem::getQuantity));
    }

    /** Группировка позиций по id заказа. */
    public Map<UUID, List<OrderItem>> groupByOrder(List<OrderItem> items) {
        return items.stream().collect(Collectors.groupingBy(o -> o.getOrder().getId()));
    }

    /** Полный OrderDto по заказу и его позициям (замена buildOrderDto и buildOrderDtoForPayment). */
    public OrderDto toDto(Order order, List<OrderItem> items) {
        return toDto(order, Map.of(order.getId(), items));
    }

    public OrderDto toDto(Order order, Map<UUID, List<OrderItem>> itemsByOrder) {
        List<OrderItem> currentItems = itemsByOrder.getOrDefault(order.getId(), Collections.emptyList());

        return OrderDto.builder()
                .orderId(order.getId())
                .shoppingCartId(order.getShoppingCartId())
                .products(toProductsMap(currentItems))
                .paymentId(order.getPaymentId())
                .deliveryId(order.getDeliveryId())
                .state(order.getState())
                .deliveryWeight(order.getDeliveryWeight())
                .deliveryVolume(order.getDeliveryVolume())
                .fragile(order.getFragile())
                .totalPrice(order.getTotalPrice())
                .deliveryPrice(order.getDeliveryPrice())
                .productPrice(order.getProductPrice())
                .build();
    }

    /** OrderDto для запроса на создание платежа. */
    public OrderDto toPaymentRequest(Order order, Map<UUID, Long> products) {
        return OrderDto.builder()
                .orderId(order.getId())
                .shoppingCartId(order.getShoppingCartId())
                .products(products)
                .deliveryId(order.getDeliveryId())
                .paymentId(order.getPaymentId())
                .state(order.getState())
                .deliveryWeight(order.getDeliveryWeight())
                .deliveryVolume(order.getDeliveryVolume())
                .fragile(order.getFragile())
                .totalPrice(order.getTotalPrice())
                .deliveryPrice(order.getDeliveryPrice())
                .productPrice(order.getProductPrice())
                .build();
    }

    /** OrderDto для расчёта стоимости товаров. */
    public OrderDto toProductCostRequest(UUID orderId, Map<UUID, Long> products) {
        return OrderDto.builder()
                .orderId(orderId)
                .products(products)
                .build();
    }

    /** OrderDto для расчёта доставки (только физические параметры). */
    public OrderDto toDeliveryCalcRequest(Order order) {
        return OrderDto.builder()
                .orderId(order.getId())
                .deliveryWeight(order.getDeliveryWeight())
                .deliveryVolume(order.getDeliveryVolume())
                .fragile(order.getFragile())
                .build();
    }

    /** OrderDto для расчёта итоговой суммы (товары + доставка). */
    public OrderDto toTotalCostRequest(Order order, Map<UUID, Long> products) {
        return OrderDto.builder()
                .orderId(order.getId())
                .shoppingCartId(order.getShoppingCartId())
                .products(products)
                .deliveryWeight(order.getDeliveryWeight())
                .deliveryVolume(order.getDeliveryVolume())
                .fragile(order.getFragile())
                .deliveryPrice(order.getDeliveryPrice())
                .build();
    }
}
