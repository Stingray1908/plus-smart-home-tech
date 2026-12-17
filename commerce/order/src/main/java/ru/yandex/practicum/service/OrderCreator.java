package ru.yandex.practicum.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mapper.OrderMapper;
import ru.yandex.practicum.api.DeliveryServiceApi;
import ru.yandex.practicum.api.WarehouseServiceApi;
import ru.yandex.practicum.dto.*;
import ru.yandex.practicum.entity.Order;
import ru.yandex.practicum.entity.OrderItem;
import ru.yandex.practicum.repository.OrderItemRepository;
import ru.yandex.practicum.repository.OrderRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Создание заказа: проверка наличия на складе, создание заказа и позиций,
 * создание доставки, расчёт доставки и запуск оплаты.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderCreator {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final WarehouseServiceApi warehouseServiceApi;
    private final DeliveryServiceApi deliveryServiceApi;
    private final PaymentHandler paymentHandler;
    private final OrderMapper orderMapper;

    @Transactional
    public OrderDto create(CreateNewOrderRequest request) {
        ShoppingCartDto cart = validateCartNotEmpty(request.getShoppingCart());

        // 1. Проверка наличия на складе
        var checkResponse = warehouseServiceApi.check(cart);
        if (!checkResponse.getStatusCode().is2xxSuccessful()) {
            throw new IllegalStateException("Не удалось проверить наличие товаров на складе");
        }
        BookedProductsDto booked = checkResponse.getBody();
        if (booked == null) {
            throw new IllegalStateException("Склад не вернул данные о бронировании");
        }

        double totalWeight = booked.getDeliveryWeight();
        double totalVolume = booked.getDeliveryVolume();
        boolean fragile = booked.isFragile();

        // 2. Получаем адрес склада
        AddressDto warehouseAddress = warehouseServiceApi.getAddress().getBody();

        // 3. Адрес доставки
        AddressDto deliveryAddress = request.getDeliveryAddress();
        if (deliveryAddress == null) {
            throw new IllegalArgumentException("Адрес доставки обязателен для создания заказа");
        }

        // 4. Создаём заказ (статус NEW)
        Order order = Order.builder()
                .shoppingCartId(cart.getShoppingCartId())
                .state(OrderStatus.NEW)
                .totalPrice(BigDecimal.ZERO)
                .productPrice(BigDecimal.ZERO)
                .deliveryPrice(BigDecimal.ZERO)
                .deliveryWeight(totalWeight)
                .deliveryVolume(totalVolume)
                .fragile(fragile)
                .build();
        order = orderRepository.save(order);

        // 5. Создаём позиции заказа
        List<OrderItem> items = orderMapper.toOrderItems(order, cart.getProducts());
        orderItemRepository.saveAll(items);

        BigDecimal productPriceValue = calculateProductPrice(order, items);
        order.setProductPrice(productPriceValue);
        order.setTotalPrice(productPriceValue); // пока без доставки
        orderRepository.save(order);

        // 6. Создаём доставку
        DeliveryDto deliveryDto = DeliveryDto.builder()
                .fromAddress(warehouseAddress)
                .toAddress(deliveryAddress)
                .orderId(order.getId())
                .deliveryState(DeliveryState.CREATED)
                .build();

        var deliveryResponse = deliveryServiceApi.createOrUpdateDelivery(deliveryDto);
        if (!deliveryResponse.getStatusCode().is2xxSuccessful() || deliveryResponse.getBody() == null) {
            throw new IllegalStateException("Не удалось создать доставку в сервисе доставки");
        }
        deliveryDto = deliveryResponse.getBody();
        UUID deliveryId = deliveryDto.getDeliveryId();
        if (deliveryId == null) {
            throw new IllegalStateException("Сервис доставки не вернул deliveryId");
        }

        order.setDeliveryId(deliveryId);
        orderRepository.save(order);

        // 7. Расчёт стоимости доставки
        BigDecimal deliveryPriceValue = calculateDeliveryCost(order);
        order.setDeliveryPrice(deliveryPriceValue);
        orderRepository.save(order);

        // 8. Запуск процесса оплаты
        OrderDto orderDtoForPayment = orderMapper.toPaymentRequest(order, cart.getProducts());
        PaymentDto paymentDto = paymentHandler.createPayment(orderDtoForPayment);

        order.setPaymentId(paymentDto.getPaymentId());
        order.setTotalPrice(paymentDto.getTotalPayment() != null
                ? paymentDto.getTotalPayment()
                : BigDecimal.ZERO);
        orderRepository.save(order);

        return orderMapper.toDto(order, items);
    }

    // ------------------------------------------------------------------
    // Вспомогательные методы
    // ------------------------------------------------------------------

    private ShoppingCartDto validateCartNotEmpty(ShoppingCartDto cart) {
        if (cart == null || cart.getProducts() == null || cart.getProducts().isEmpty()) {
            throw new IllegalArgumentException("Корзина не может быть пустой");
        }
        return cart;
    }

    private BigDecimal calculateProductPrice(Order order, List<OrderItem> items) {
        return paymentHandler.calculateProductCost(
                orderMapper.toProductCostRequest(order.getId(), orderMapper.toProductsMap(items)));
    }

    private BigDecimal calculateDeliveryCost(Order order) {
        var response = deliveryServiceApi.calculateDeliveryCost(orderMapper.toDeliveryCalcRequest(order));
        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new IllegalStateException(
                    "Не удалось рассчитать стоимость доставки: сервис вернул статус " + response.getStatusCode()
            );
        }
        return response.getBody();
    }
}
