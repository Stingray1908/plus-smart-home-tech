package ru.yandex.practicum.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.OrderMapper;
import ru.yandex.practicum.api.CartServiceApi;
import ru.yandex.practicum.api.DeliveryServiceApi;
import ru.yandex.practicum.api.WarehouseServiceApi;
import ru.yandex.practicum.dto.*;
import ru.yandex.practicum.entity.Order;
import ru.yandex.practicum.entity.OrderItem;

import ru.yandex.practicum.exception.*;
import ru.yandex.practicum.repository.OrderItemRepository;
import ru.yandex.practicum.repository.OrderRepository;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final WarehouseServiceApi warehouseServiceApi;
    private final CartServiceApi cartServiceApi;
    private final DeliveryServiceApi deliveryServiceApi;
    private final OrderStatusService statusService;
    private final PaymentHandler paymentHandler;
    private final OrderMapper orderMapper;

    /**
     * Оплата заказа: только если статус ASSEMBLED и все цены рассчитаны.
     */
    @Transactional
    public OrderDto payOrder(UUID orderId) {
        Order order = findOrderOrFail(orderId);
        validateOrderForPayment(order);

        log.info("Начинаем процесс оплаты для заказа {} (статус ASSEMBLED)", orderId);

        Map<UUID, Long> productsMap = orderMapper.toProductsMap(orderItemRepository.findByOrderId(orderId));
        OrderDto requestDto = orderMapper.toPaymentRequest(order, productsMap);

        PaymentDto paymentDto = paymentHandler.createPayment(requestDto);

        order.setPaymentId(paymentDto.getPaymentId());
        order.setState(OrderStatus.ON_PAYMENT);
        // save будет вызван в конце транзакции

        return orderMapper.toDto(order, orderItemRepository.findByOrderId(orderId));
    }

    /**
     * Создание заказа: проверка наличия, создание доставки, расчёт доставки, запуск оплаты.
     */
    @Transactional
    public OrderDto createOrder(CreateNewOrderRequest request) {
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

    /**
     * Получение заказов пользователя.
     */
    public List<OrderDto> getOrdersByUsername(String username, int page, int size) {
        if (username == null || username.isBlank()) {
            throw new NotAuthorizedUserException("Username must not be empty", "Имя пользователя не должно быть пустым", 401);
        }

        var cartResponse = cartServiceApi.getShoppingCart(username);
        ShoppingCartDto cart = cartResponse.getBody();
        if (cart == null || cart.getShoppingCartId() == null) return Collections.emptyList();

        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<Order> orderPage = orderRepository.findByShoppingCartId(cart.getShoppingCartId(), pageable);
        if (orderPage.isEmpty()) return Collections.emptyList();

        List<UUID> orderIds = orderPage.getContent().stream().map(Order::getId).toList();
        List<OrderItem> allItems = orderItemRepository.findByOrderIdIn(orderIds);
        Map<UUID, List<OrderItem>> itemsByOrder = orderMapper.groupByOrder(allItems);

        return orderPage.getContent().stream()
                .map(order -> orderMapper.toDto(order, itemsByOrder))
                .toList();
    }

    /**
     * Возврат товара.
     */
    @Transactional
    public OrderDto returnOrder(ProductReturnRequest request) {
        UUID orderId = request.getOrderId();
        Map<UUID, Long> productsToReturn = request.getProducts();

        if (productsToReturn == null || productsToReturn.isEmpty()) {
            throw new IllegalArgumentException("Список возвращаемых товаров не может быть пустым");
        }

        Order order = findOrderOrFail(orderId);
        OrderStatus currentState = order.getState();

        if (!currentState.canReturn()) {
            throw new IllegalStateException("Возврат невозможен для заказа со статусом: " + currentState);
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        Map<UUID, OrderItem> itemMap = items.stream()
                .collect(Collectors.toMap(OrderItem::getProductId, i -> i));

        BigDecimal newProductPrice = BigDecimal.ZERO;
        Map<UUID, Long> finalProductsToReturnToWarehouse = new HashMap<>();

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
                finalProductsToReturnToWarehouse.put(productId, returnQty);
            }
        }

        if (!finalProductsToReturnToWarehouse.isEmpty()) {
            log.info("Отправляем возврат товаров на склад для заказа {}", orderId);
            warehouseServiceApi.returnProducts(finalProductsToReturnToWarehouse);
        } else {
            log.info("Склад не вызывается: статус ASSEMBLY_FAILED или товаров для возврата нет");
        }

        order.setProductPrice(newProductPrice);
        order.setTotalPrice(newProductPrice.add(order.getDeliveryPrice()));

        boolean allItemsReturned = items.stream().allMatch(i -> i.getQuantity() == 0);

        if (allItemsReturned) {
            order.setState(OrderStatus.CANCELED);
            log.info("Все товары возвращены, переводим заказ {} в CANCELED", orderId);
        } else {
            order.setState(OrderStatus.PRODUCT_RETURNED);
            log.info("Частичный возврат для заказа {}, статус PRODUCT_RETURNED", orderId);
        }

        orderRepository.save(order);
        orderItemRepository.saveAll(items);

        return orderMapper.toDto(order, items);
    }

    /**
     * Расчёт доставки.
     */
    @Transactional
    public OrderDto calculateDelivery(UUID orderId) {
        log.debug("Начало расчёта доставки для заказа: {}", orderId);

        Order order = findOrderOrFail(orderId);

        if (order.getDeliveryWeight() == null && order.getDeliveryVolume() == null) {
            throw new IllegalArgumentException("Недостаточно данных для расчёта доставки (вес/объём)");
        }

        OrderDto requestDto = orderMapper.toDeliveryCalcRequest(order);

        log.info("Вызов сервиса доставки для заказа {}", orderId);
        ResponseEntity<BigDecimal> response;
        try {
            response = deliveryServiceApi.calculateDeliveryCost(requestDto);
        } catch (FeignException e) {
            log.error("Сервис доставки недоступен. Заказ: {}. Ошибка: {}", orderId, e.getMessage());
            throw new IllegalStateException("Сервис доставки (delivery) временно недоступен");
        }

        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new IllegalStateException(
                    "Не удалось рассчитать доставку: сервис вернул статус " + response.getStatusCode()
            );
        }

        BigDecimal deliveryPrice = response.getBody();
        log.info("Стоимость доставки для заказа {}: {}", orderId, deliveryPrice);

        order.setDeliveryPrice(deliveryPrice);
        orderRepository.save(order);

        return orderMapper.toDto(order, orderItemRepository.findByOrderId(orderId));
    }

    /**
     * Расчёт итоговой стоимости.
     */
    @Transactional
    public OrderDto calculateTotal(UUID orderId) {
        Order order = findOrderOrFail(orderId);

        if (order.getDeliveryPrice() == null || order.getDeliveryPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new NotEnoughInfoInOrderToCalculateException(
                    "Сначала рассчитайте доставку через /api/v1/order/calculate/delivery", 400
            );
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        Map<UUID, Long> productsMap = orderMapper.toProductsMap(items);

        OrderDto requestDto = orderMapper.toTotalCostRequest(order, productsMap);

        BigDecimal totalAmount = paymentHandler.calculateTotalCost(requestDto);

        order.setTotalPrice(totalAmount);
        orderRepository.save(order);

        return orderMapper.toDto(order, items);
    }

    @Transactional
    public OrderDto markAssembled(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Заказ не найден: " + orderId));

        if (!order.getState().equals(OrderStatus.NEW)) {
            throw new IllegalStateException("Нельзя собирать заказ со статусом: " + order.getState());
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        if (items.isEmpty()) {
            throw new IllegalStateException("В заказе нет товаров");
        }

        Map<UUID, Long> productsMap = orderMapper.toProductsMap(items);
        AssemblyProductsForOrderRequest request = new AssemblyProductsForOrderRequest(orderId, productsMap);

        ResponseEntity<BookedProductsDto> response = warehouseServiceApi.assembleOrder(request);
        BookedProductsDto booked = response.getBody();
        if (booked == null) {
            throw new IllegalStateException("Склад не вернул данные о бронировании");
        }

        order.setDeliveryWeight(booked.getDeliveryWeight());
        order.setDeliveryVolume(booked.getDeliveryVolume());
        order.setFragile(booked.isFragile());

        order.setState(OrderStatus.ASSEMBLED);
        orderRepository.save(order);

        log.info("Заказ {} собран: вес={}, объём={}, хрупкий={}",
                order.getId(), order.getDeliveryWeight(), order.getDeliveryVolume(), order.getFragile());

        return orderMapper.toDto(order, items);
    }

    @Transactional
    public OrderDto markAssemblyFailed(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Заказ не найден: " + orderId));

        if (!order.getState().equals(OrderStatus.NEW) && !order.getState().equals(OrderStatus.ASSEMBLED)) {
            throw new IllegalStateException(
                    "Недопустимый статус для отмены сборки: текущий статус = " + order.getState()
            );
        }

        if (order.getState().equals(OrderStatus.NEW)) {
            order.setState(OrderStatus.ASSEMBLY_FAILED);
            orderRepository.save(order);
            log.info("Заказ {} переведён в ASSEMBLY_FAILED (статус был NEW, брони не было)", orderId);
            return orderMapper.toDto(order, List.of());
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);

        if (!items.isEmpty()) {
            Map<UUID, Long> productsToReturn = orderMapper.toProductsMap(items);

            try {
                warehouseServiceApi.returnProducts(productsToReturn);
                log.info("Остатки товаров для заказа {} возвращены на склад", orderId);
            } catch (Exception e) {
                log.error("Не удалось вернуть товары на склад для заказа {}. Статус не изменён.", orderId, e);
                throw new IllegalStateException("Склад недоступен, невозможно откатить бронь товаров");
            }
        } else {
            log.warn("В заказе {} нет позиций, хотя статус ASSEMBLED", orderId);
        }

        order.setState(OrderStatus.ASSEMBLY_FAILED);
        order.setDeliveryWeight(0.0);
        order.setDeliveryVolume(0.0);
        order.setFragile(false);
        orderRepository.save(order);
        log.info("Сборка заказа {} отменена, статус: ASSEMBLY_FAILED", order.getId());

        return orderMapper.toDto(order, items);
    }

    public OrderDto markDelivered(UUID orderId) {
        return markOrderStatus(orderId, OrderStatus.DELIVERED,
                "Заказ {} доставлен, статус установлен: DELIVERED");
    }

    public OrderDto markDeliveryFailed(UUID orderId) {
        return markOrderStatus(orderId, OrderStatus.DELIVERY_FAILED,
                "Доставка заказа {} завершилась ошибкой, статус установлен: DELIVERY_FAILED");
    }

    @Transactional
    public OrderDto markOrderPaymentAsPaid(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoOrderFoundException("Заказ не найден для обновления статуса", 404));

        order.setState(OrderStatus.PAID);
        orderRepository.save(order);
        log.info("Заказ {} помечен как оплаченный, статус: {}", orderId, order.getState());

        return orderMapper.toDto(order, orderItemRepository.findByOrderId(orderId));
    }

    @Transactional
    public OrderDto markOrderPaymentAsFailed(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoOrderFoundException("Заказ не найден для обновления статуса", 404));

        order.setState(OrderStatus.NEW);
        orderRepository.save(order);
        log.info("Заказ {} помечен как ошибка оплаты, статус: {}", orderId, order.getState());

        return orderMapper.toDto(order, orderItemRepository.findByOrderId(orderId));
    }

    @Transactional
    public OrderDto markCompleted(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoOrderFoundException("Заказ не найден: " + orderId, 404));

        statusService.transitionTo(orderId, OrderStatus.COMPLETED);

        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        Map<UUID, List<OrderItem>> itemsByOrder = orderMapper.groupByOrder(items);

        log.info("Заказ {} помечен как завершённый (COMPLETED)", orderId);

        return orderMapper.toDto(order, itemsByOrder);
    }

    // ------------------------------------------------------------------
    // Вспомогательные методы
    // ------------------------------------------------------------------

    private OrderDto markOrderStatus(UUID orderId, OrderStatus targetStatus, String actionLog) {
        if (orderId == null) {
            throw new IllegalArgumentException("orderId обязателен");
        }

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoOrderFoundException("Заказ не найден: " + orderId, 404));

        statusService.transitionTo(orderId, targetStatus);

        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        Map<UUID, List<OrderItem>> itemsByOrder = orderMapper.groupByOrder(items);

        log.info(actionLog, orderId);
        return orderMapper.toDto(order, itemsByOrder);
    }

    private Order findOrderOrFail(UUID orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> {
                    log.warn("Заказ не найден: orderId={}", orderId);
                    throw new NoOrderFoundException("Заказ не найден: " + orderId, 404);
                });
    }

    private void validateOrderForPayment(Order order) {
        if (order.getState() != OrderStatus.ASSEMBLED) {
            log.warn("Нельзя оплатить заказ {}: статус={}, ожидается ASSEMBLED", order.getId(), order.getState());
            throw new IllegalStateException(
                    "Оплата возможна только для заказа со статусом ASSEMBLED. Текущий статус: " + order.getState()
            );
        }
        if (order.getDeliveryPrice() == null || order.getDeliveryPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new NotEnoughInfoInOrderToCalculateException(
                    "Сначала рассчитайте доставку через /api/v1/order/calculate/delivery", 400
            );
        }
        if (order.getTotalPrice() == null || order.getTotalPrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new NotEnoughInfoInOrderToCalculateException(
                    "Сначала рассчитайте полную стоимость через /api/v1/order/calculate/total", 400
            );
        }
    }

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
