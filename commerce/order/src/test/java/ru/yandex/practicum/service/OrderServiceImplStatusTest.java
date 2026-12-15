package ru.yandex.practicum.service;

import feign.FeignException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.ResponseEntity;
import ru.yandex.practicum.OrderMapper;
import ru.yandex.practicum.api.CartServiceApi;
import ru.yandex.practicum.api.DeliveryServiceApi;
import ru.yandex.practicum.api.WarehouseServiceApi;
import ru.yandex.practicum.dto.*;
import ru.yandex.practicum.entity.Order;
import ru.yandex.practicum.entity.OrderItem;
import ru.yandex.practicum.exception.NoOrderFoundException;
import ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException;
import ru.yandex.practicum.repository.OrderItemRepository;
import ru.yandex.practicum.repository.OrderRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Фиксирует бизнес-логику статусов OrderService:
 * после вызова метода заказ должен оказаться именно в том статусе,
 * который выставляет OrderStatusService (или остаться прежним при ошибке).
 * Мок OrderStatusService имитирует контракт реального сервиса:
 * transitionTo(Order, OrderStatus) выставляет статус и сохраняет заказ.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderServiceImplStatusTest {

    private static final UUID ORDER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID CART_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID PRODUCT_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID DELIVERY_ID = UUID.fromString("00000000-0000-0000-0000-00000000000d");
    private static final UUID PAYMENT_ID = UUID.fromString("00000000-0000-0000-0000-00000000000e");

    private static final List<OrderStatus> ALL_STATUSES = List.of(OrderStatus.values());

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderItemRepository orderItemRepository;
    @Mock
    private WarehouseServiceApi warehouseServiceApi;
    @Mock
    private CartServiceApi cartServiceApi;
    @Mock
    private DeliveryServiceApi deliveryServiceApi;
    @Mock
    private OrderStatusService statusService;
    @Mock
    private PaymentHandler paymentHandler;
    @Mock
    private OrderMapper orderMapper;

    @InjectMocks
    private OrderServiceImpl service;

    // ---------------- фикстуры ----------------

    private Order order(OrderStatus state) {
        return Order.builder()
                .id(ORDER_ID)
                .shoppingCartId(CART_ID)
                .state(state)
                .productPrice(new BigDecimal("500"))
                .deliveryPrice(new BigDecimal("100"))
                .totalPrice(new BigDecimal("600"))
                .deliveryWeight(10.0)
                .deliveryVolume(2.0)
                .fragile(false)
                .build();
    }

    private OrderItem item(UUID productId, long qty, String price) {
        return OrderItem.builder()
                .productId(productId)
                .quantity(qty)
                .priceAtMoment(new BigDecimal(price))
                .build();
    }

    private List<OrderItem> items() {
        return List.of(item(PRODUCT_A, 5, "100"));
    }

    private static ShoppingCartDto cart(Map<UUID, Long> products) {
        return ShoppingCartDto.builder()
                .shoppingCartId(CART_ID)
                .products(products)
                .build();
    }

    /** Имитация контракта реального OrderStatusService: entity-перегрузка выставляет статус и сохраняет заказ. */
    private void stubTransitionTo(Order order, OrderStatus target) {
        doAnswer(inv -> {
            Order o = inv.getArgument(0, Order.class);
            o.setState(target);
            orderRepository.save(o);
            return null;
        }).when(statusService).transitionTo(any(Order.class), eq(target));
    }

    // ---------------- payOrder ----------------

    @Test
    @DisplayName("payOrder: ASSEMBLED -> ON_PAYMENT")
    void payOrder_assembledBecomesOnPayment() {
        Order order = order(OrderStatus.ASSEMBLED);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(ORDER_ID)).thenReturn(items());
        when(orderMapper.toPaymentRequest(eq(order), anyMap())).thenReturn(new OrderDto());
        when(paymentHandler.createPayment(any(OrderDto.class))).thenReturn(
                PaymentDto.builder().paymentId(PAYMENT_ID).totalPayment(new BigDecimal("600")).build());
        stubTransitionTo(order, OrderStatus.ON_PAYMENT);

        service.payOrder(ORDER_ID);

        assertThat(order.getState()).isEqualTo(OrderStatus.ON_PAYMENT);
        assertThat(order.getPaymentId()).isEqualTo(PAYMENT_ID);

        verify(statusService).transitionTo(order, OrderStatus.ON_PAYMENT);
        verify(orderItemRepository, atLeastOnce()).findByOrderId(ORDER_ID);
        verify(paymentHandler).createPayment(any(OrderDto.class));
    }

    static List<OrderStatus> notAssembled() {
        return ALL_STATUSES.stream().filter(s -> s != OrderStatus.ASSEMBLED).toList();
    }

    @ParameterizedTest
    @MethodSource("notAssembled")
    @DisplayName("payOrder: любой статус кроме ASSEMBLED -> IllegalStateException, статус не меняется")
    void payOrder_wrongStatus(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.payOrder(ORDER_ID))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getState()).isEqualTo(initial);
        verifyNoInteractions(paymentHandler);
        verify(orderRepository, never()).save(any());
    }

    // ---------------- createOrder ----------------

    @Test
    @DisplayName("createOrder: заказ создаётся в статусе NEW; склад, доставка и оплата вызваны")
    void createOrder_statusIsNew() {
        ShoppingCartDto cart = cart(Map.of(PRODUCT_A, 2L));
        CreateNewOrderRequest request = CreateNewOrderRequest.builder()
                .shoppingCart(cart)
                .deliveryAddress(new AddressDto())
                .build();

        when(warehouseServiceApi.check(cart)).thenReturn(ResponseEntity.ok(
                BookedProductsDto.builder().deliveryWeight(10.0).deliveryVolume(2.0).fragile(true).build()));
        when(warehouseServiceApi.getAddress()).thenReturn(ResponseEntity.ok(new AddressDto()));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            if (o.getId() == null) o.setId(ORDER_ID);
            return o;
        });
        when(orderMapper.toOrderItems(any(Order.class), eq(cart.getProducts()))).thenReturn(List.of());
        when(orderMapper.toProductCostRequest(any(UUID.class), anyMap())).thenReturn(new OrderDto());
        when(orderMapper.toDeliveryCalcRequest(any(Order.class))).thenReturn(new OrderDto());
        when(orderMapper.toPaymentRequest(any(Order.class), anyMap())).thenReturn(new OrderDto());
        when(deliveryServiceApi.createOrUpdateDelivery(any(DeliveryDto.class)))
                .thenReturn(ResponseEntity.ok(DeliveryDto.builder().deliveryId(DELIVERY_ID).build()));
        when(deliveryServiceApi.calculateDeliveryCost(any(OrderDto.class)))
                .thenReturn(ResponseEntity.ok(new BigDecimal("100")));
        when(paymentHandler.createPayment(any(OrderDto.class))).thenReturn(
                PaymentDto.builder().paymentId(PAYMENT_ID).totalPayment(new BigDecimal("600")).build());

        service.createOrder(request);

        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository, atLeastOnce()).save(saved.capture());
        assertThat(saved.getAllValues())
                .allSatisfy(o -> assertThat(o.getState()).isEqualTo(OrderStatus.NEW));

        verify(warehouseServiceApi).check(cart);
        verify(warehouseServiceApi).getAddress();
        verify(deliveryServiceApi).createOrUpdateDelivery(any(DeliveryDto.class));
        verify(deliveryServiceApi).calculateDeliveryCost(any(OrderDto.class));
        verify(paymentHandler).calculateProductCost(any(OrderDto.class));
        verify(paymentHandler).createPayment(any(OrderDto.class));
        verify(orderItemRepository, atLeastOnce()).saveAll(anyList());
    }

    static Stream<Arguments> invalidCreateOrders() {
        return Stream.of(
                Arguments.of("корзина не задана", new CreateNewOrderRequest()),
                Arguments.of("корзина пустая",
                        CreateNewOrderRequest.builder().shoppingCart(cart(Map.of())).build()));
    }

    @ParameterizedTest
    @MethodSource("invalidCreateOrders")
    @DisplayName("createOrder: некорректная корзина -> IllegalArgumentException, внешних вызовов нет")
    void createOrder_invalidCart(String caseName, CreateNewOrderRequest request) {
        assertThatThrownBy(() -> service.createOrder(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("пустой");

        verifyNoInteractions(warehouseServiceApi, deliveryServiceApi, paymentHandler, orderItemRepository);
        verify(orderRepository, never()).save(any());
    }

    // ---------------- returnOrder ----------------

    static List<OrderStatus> returnableStatuses() {
        return ALL_STATUSES.stream().filter(OrderStatus::canReturn).toList();
    }

    @ParameterizedTest
    @MethodSource("returnableStatuses")
    @DisplayName("returnOrder: частичный возврат -> PRODUCT_RETURNED")
    void returnOrder_partial(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(ORDER_ID)).thenReturn(items());
        stubTransitionTo(order, OrderStatus.PRODUCT_RETURNED);

        service.returnOrder(new ProductReturnRequest(ORDER_ID, Map.of(PRODUCT_A, 2L)));

        assertThat(order.getState()).isEqualTo(OrderStatus.PRODUCT_RETURNED);
        if (initial == OrderStatus.ASSEMBLY_FAILED) {
            verifyNoInteractions(warehouseServiceApi);
        } else {
            verify(warehouseServiceApi).returnProducts(anyMap());
        }
        verify(statusService).transitionTo(order, OrderStatus.PRODUCT_RETURNED);
        verify(orderRepository, atLeastOnce()).save(order);
    }

    @ParameterizedTest
    @MethodSource("returnableStatuses")
    @DisplayName("returnOrder: полный возврат -> CANCELED")
    void returnOrder_full(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(ORDER_ID)).thenReturn(items());
        stubTransitionTo(order, OrderStatus.CANCELED);

        service.returnOrder(new ProductReturnRequest(ORDER_ID, Map.of(PRODUCT_A, 5L)));

        assertThat(order.getState()).isEqualTo(OrderStatus.CANCELED);
        if (initial == OrderStatus.ASSEMBLY_FAILED) {
            verifyNoInteractions(warehouseServiceApi);
        } else {
            verify(warehouseServiceApi).returnProducts(anyMap());
        }
        verify(statusService).transitionTo(order, OrderStatus.CANCELED);
        verify(orderRepository, atLeastOnce()).save(order);
    }

    static List<OrderStatus> notReturnableStatuses() {
        return ALL_STATUSES.stream().filter(s -> !s.canReturn()).toList();
    }

    @ParameterizedTest
    @MethodSource("notReturnableStatuses")
    @DisplayName("returnOrder: из статуса без canReturn -> IllegalStateException, статус не меняется")
    void returnOrder_notReturnableStatus(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.returnOrder(new ProductReturnRequest(ORDER_ID, Map.of(PRODUCT_A, 1L))))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getState()).isEqualTo(initial);
        verifyNoInteractions(warehouseServiceApi);
        verify(orderRepository, never()).save(any());
    }

    @Test
    @DisplayName("returnOrder: вернуть больше, чем есть -> IllegalArgumentException, статус не меняется")
    void returnOrder_tooMany() {
        Order order = order(OrderStatus.ON_PAYMENT);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(ORDER_ID)).thenReturn(items());

        assertThatThrownBy(() -> service.returnOrder(new ProductReturnRequest(ORDER_ID, Map.of(PRODUCT_A, 10L))))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(order.getState()).isEqualTo(OrderStatus.ON_PAYMENT);
        verify(warehouseServiceApi, never()).returnProducts(anyMap());
        verify(orderRepository, never()).save(any());
    }

    // ---------------- calculateDelivery ----------------

    @ParameterizedTest
    @MethodSource("allStatuses")
    @DisplayName("calculateDelivery: статус не меняется независимо от исходного")
    void calculateDelivery_statusUnchanged(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderMapper.toDeliveryCalcRequest(order)).thenReturn(new OrderDto());
        when(deliveryServiceApi.calculateDeliveryCost(any(OrderDto.class)))
                .thenReturn(ResponseEntity.ok(new BigDecimal("77.70")));

        service.calculateDelivery(ORDER_ID);

        assertThat(order.getState()).isEqualTo(initial);
        verify(deliveryServiceApi).calculateDeliveryCost(any(OrderDto.class));
        verify(orderRepository, atLeastOnce()).save(order);
    }

    static List<OrderStatus> allStatuses() {
        return ALL_STATUSES;
    }

    @Test
    @DisplayName("calculateDelivery: FeignException -> IllegalStateException, статус не меняется")
    void calculateDelivery_feignError_keepsStatus() {
        Order order = order(OrderStatus.NEW);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderMapper.toDeliveryCalcRequest(order)).thenReturn(new OrderDto());
        when(deliveryServiceApi.calculateDeliveryCost(any(OrderDto.class)))
                .thenThrow(mock(FeignException.class));

        assertThatThrownBy(() -> service.calculateDelivery(ORDER_ID))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getState()).isEqualTo(OrderStatus.NEW);
        verify(orderRepository, never()).save(any());
    }

    // ---------------- calculateTotal ----------------

    @ParameterizedTest
    @MethodSource("allStatuses")
    @DisplayName("calculateTotal: статус не меняется независимо от исходного")
    void calculateTotal_statusUnchanged(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(ORDER_ID)).thenReturn(items());
        when(orderMapper.toTotalCostRequest(eq(order), anyMap())).thenReturn(new OrderDto());
        when(paymentHandler.calculateTotalCost(any(OrderDto.class))).thenReturn(new BigDecimal("600"));

        service.calculateTotal(ORDER_ID);

        assertThat(order.getState()).isEqualTo(initial);
        verify(paymentHandler).calculateTotalCost(any(OrderDto.class));
        verify(orderRepository, atLeastOnce()).save(order);
    }

    @ParameterizedTest
    @MethodSource("allStatuses")
    @DisplayName("calculateTotal: deliveryPrice = 0 -> NotEnoughInfo..., статус не меняется")
    void calculateTotal_withoutDeliveryPrice(OrderStatus initial) {
        Order order = order(initial);
        order.setDeliveryPrice(BigDecimal.ZERO);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.calculateTotal(ORDER_ID))
                .isInstanceOf(NotEnoughInfoInOrderToCalculateException.class);

        assertThat(order.getState()).isEqualTo(initial);
        verifyNoInteractions(paymentHandler);
        verify(orderRepository, never()).save(any());
    }

    // ---------------- markAssembled ----------------

    @Test
    @DisplayName("markAssembled: NEW -> ASSEMBLED, склад вызван")
    void markAssembled_newBecomesAssembled() {
        Order order = order(OrderStatus.NEW);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(ORDER_ID)).thenReturn(items());
        when(orderMapper.toProductsMap(anyList())).thenReturn(Map.of(PRODUCT_A, 5L));
        when(warehouseServiceApi.assembleOrder(any(AssemblyProductsForOrderRequest.class)))
                .thenReturn(ResponseEntity.ok(
                        BookedProductsDto.builder().deliveryWeight(15.5).deliveryVolume(3.0).fragile(true).build()));
        stubTransitionTo(order, OrderStatus.ASSEMBLED);

        service.markAssembled(ORDER_ID);

        assertThat(order.getState()).isEqualTo(OrderStatus.ASSEMBLED);
        verify(statusService).transitionTo(order, OrderStatus.ASSEMBLED);
        verify(warehouseServiceApi).assembleOrder(any(AssemblyProductsForOrderRequest.class));
        verify(orderRepository, atLeastOnce()).save(order);
    }

    static List<OrderStatus> notNew() {
        return ALL_STATUSES.stream().filter(s -> s != OrderStatus.NEW).toList();
    }

    @ParameterizedTest
    @MethodSource("notNew")
    @DisplayName("markAssembled: статус не NEW -> IllegalStateException, статус не меняется")
    void markAssembled_wrongStatus(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.markAssembled(ORDER_ID))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getState()).isEqualTo(initial);
        verifyNoInteractions(warehouseServiceApi);
        verify(orderRepository, never()).save(any());
    }

    // ---------------- markAssemblyFailed ----------------

    @Test
    @DisplayName("markAssemblyFailed из NEW: -> ASSEMBLY_FAILED, склад не вызывается")
    void markAssemblyFailed_fromNew() {
        Order order = order(OrderStatus.NEW);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        stubTransitionTo(order, OrderStatus.ASSEMBLY_FAILED);

        service.markAssemblyFailed(ORDER_ID);

        assertThat(order.getState()).isEqualTo(OrderStatus.ASSEMBLY_FAILED);
        verify(statusService).transitionTo(order, OrderStatus.ASSEMBLY_FAILED);
        verifyNoInteractions(warehouseServiceApi, orderItemRepository);
        verify(orderRepository, atLeastOnce()).save(order);
    }

    @Test
    @DisplayName("markAssemblyFailed из ASSEMBLED: -> ASSEMBLY_FAILED, товары возвращены на склад")
    void markAssemblyFailed_fromAssembled() {
        Order order = order(OrderStatus.ASSEMBLED);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(ORDER_ID)).thenReturn(items());
        when(orderMapper.toProductsMap(anyList())).thenReturn(Map.of(PRODUCT_A, 5L));
        stubTransitionTo(order, OrderStatus.ASSEMBLY_FAILED);

        service.markAssemblyFailed(ORDER_ID);

        assertThat(order.getState()).isEqualTo(OrderStatus.ASSEMBLY_FAILED);
        verify(statusService).transitionTo(order, OrderStatus.ASSEMBLY_FAILED);
        verify(warehouseServiceApi).returnProducts(anyMap());
        verify(orderRepository, atLeastOnce()).save(order);
    }

    @Test
    @DisplayName("markAssemblyFailed из ASSEMBLED: склад недоступен -> IllegalStateException, статус ASSEMBLED сохранён")
    void markAssemblyFailed_warehouseError_keepsStatus() {
        Order order = order(OrderStatus.ASSEMBLED);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        when(orderItemRepository.findByOrderId(ORDER_ID)).thenReturn(items());
        when(orderMapper.toProductsMap(anyList())).thenReturn(Map.of(PRODUCT_A, 5L));
        when(warehouseServiceApi.returnProducts(anyMap())).thenThrow(new RuntimeException("склад недоступен"));

        assertThatThrownBy(() -> service.markAssemblyFailed(ORDER_ID))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getState()).isEqualTo(OrderStatus.ASSEMBLED);
        verify(orderRepository, never()).save(any());
    }

    static List<OrderStatus> notNewAndNotAssembled() {
        return ALL_STATUSES.stream()
                .filter(s -> s != OrderStatus.NEW && s != OrderStatus.ASSEMBLED)
                .toList();
    }

    @ParameterizedTest
    @MethodSource("notNewAndNotAssembled")
    @DisplayName("markAssemblyFailed: недопустимый статус -> IllegalStateException, статус не меняется")
    void markAssemblyFailed_wrongStatus(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.markAssemblyFailed(ORDER_ID))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getState()).isEqualTo(initial);
        verifyNoInteractions(warehouseServiceApi);
        verify(orderRepository, never()).save(any());
    }

    // ---------------- статусы через statusService ----------------

    @Test
    @DisplayName("markDelivered: -> DELIVERED через statusService.transitionTo")
    void markDelivered_setsDelivered() {
        Order order = order(OrderStatus.ON_DELIVERY);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        stubTransitionTo(order, OrderStatus.DELIVERED);

        service.markDelivered(ORDER_ID);

        verify(statusService).transitionTo(order, OrderStatus.DELIVERED);
        assertThat(order.getState()).isEqualTo(OrderStatus.DELIVERED);
    }

    @Test
    @DisplayName("markDeliveryFailed: -> DELIVERY_FAILED через statusService.transitionTo")
    void markDeliveryFailed_setsDeliveryFailed() {
        Order order = order(OrderStatus.ON_DELIVERY);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        stubTransitionTo(order, OrderStatus.DELIVERY_FAILED);

        service.markDeliveryFailed(ORDER_ID);

        verify(statusService).transitionTo(order, OrderStatus.DELIVERY_FAILED);
        assertThat(order.getState()).isEqualTo(OrderStatus.DELIVERY_FAILED);
    }

    @Test
    @DisplayName("markCompleted: -> COMPLETED через statusService.transitionTo")
    void markCompleted_setsCompleted() {
        Order order = order(OrderStatus.DELIVERED);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        stubTransitionTo(order, OrderStatus.COMPLETED);

        service.markCompleted(ORDER_ID);

        verify(statusService).transitionTo(order, OrderStatus.COMPLETED);
        assertThat(order.getState()).isEqualTo(OrderStatus.COMPLETED);
    }

    // ---------------- оплата: через statusService ----------------

    @ParameterizedTest
    @MethodSource("allStatuses")
    @DisplayName("markOrderPaymentAsPaid: любой статус -> PAID через statusService")
    void markPaymentPaid_setsPaid(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        stubTransitionTo(order, OrderStatus.PAID);

        service.markOrderPaymentAsPaid(ORDER_ID);

        assertThat(order.getState()).isEqualTo(OrderStatus.PAID);
        verify(statusService).transitionTo(order, OrderStatus.PAID);
        verify(orderRepository).save(order);
    }

    @ParameterizedTest
    @MethodSource("allStatuses")
    @DisplayName("markOrderPaymentAsFailed: любой статус -> NEW через statusService")
    void markPaymentFailed_setsNew(OrderStatus initial) {
        Order order = order(initial);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));
        stubTransitionTo(order, OrderStatus.NEW);

        service.markOrderPaymentAsFailed(ORDER_ID);

        assertThat(order.getState()).isEqualTo(OrderStatus.NEW);
        verify(statusService).transitionTo(order, OrderStatus.NEW);
        verify(orderRepository).save(order);
    }

    // ---------------- заказ не найден ----------------

    @Test
    @DisplayName("Заказ не найден -> NoOrderFoundException, внешних вызовов нет")
    void notFound() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.payOrder(ORDER_ID)).isInstanceOf(NoOrderFoundException.class);
        assertThatThrownBy(() -> service.calculateDelivery(ORDER_ID)).isInstanceOf(NoOrderFoundException.class);
        assertThatThrownBy(() -> service.markDelivered(ORDER_ID)).isInstanceOf(NoOrderFoundException.class);
        assertThatThrownBy(() -> service.markOrderPaymentAsPaid(ORDER_ID)).isInstanceOf(NoOrderFoundException.class);

        verifyNoInteractions(statusService, paymentHandler, warehouseServiceApi, deliveryServiceApi, orderItemRepository);
    }
}
