package ru.yandex.practicum.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.yandex.practicum.dto.OrderStatus;
import ru.yandex.practicum.entity.Order;
import ru.yandex.practicum.exception.NoOrderFoundException;
import ru.yandex.practicum.repository.OrderRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Полная матрица переходов статусов: фиксирует, какие переходы
 * разрешены и что все остальные запрещены без изменения статуса.
 */
@ExtendWith(MockitoExtension.class)
class OrderStatusServiceTest {

    private static final UUID ORDER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    /** Копия бизнес-правила из isValidTransition — фиксируем текущее поведение. */
    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED = Map.of(
            OrderStatus.NEW, Set.of(OrderStatus.ASSEMBLED, OrderStatus.PAYMENT_FAILED),
            OrderStatus.ASSEMBLED, Set.of(OrderStatus.ON_DELIVERY, OrderStatus.ASSEMBLY_FAILED),
            OrderStatus.ON_DELIVERY, Set.of(OrderStatus.COMPLETED, OrderStatus.DELIVERY_FAILED),
            OrderStatus.PAID, Set.of(OrderStatus.ASSEMBLED)
    );

    @Mock
    private OrderRepository orderRepository;

    @InjectMocks
    private OrderStatusService service;

    static Stream<Arguments> allowedTransitions() {
        return ALLOWED.entrySet().stream()
                .flatMap(e -> e.getValue().stream().map(to -> Arguments.of(e.getKey(), to)));
    }

    static Stream<Arguments> forbiddenTransitions() {
        List<Arguments> cases = new ArrayList<>();
        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                if (ALLOWED.getOrDefault(from, Set.of()).contains(to)) continue;
                cases.add(Arguments.of(from, to));
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0} -> {1}: статус меняется")
    @MethodSource("allowedTransitions")
    void allowedTransitionApplied(OrderStatus from, OrderStatus to) {
        Order order = order(from);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        service.transitionTo(ORDER_ID, to);

        assertThat(order.getState()).isEqualTo(to);
        verify(orderRepository).findById(ORDER_ID);
    }

    @ParameterizedTest(name = "{0} -> {1}: переход запрещён")
    @MethodSource("forbiddenTransitions")
    void forbiddenTransitionRejected(OrderStatus from, OrderStatus to) {
        Order order = order(from);
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.transitionTo(ORDER_ID, to))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getState()).isEqualTo(from);
    }

    @Test
    @DisplayName("Заказ не найден -> NoOrderFoundException")
    void orderNotFound() {
        when(orderRepository.findById(ORDER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.transitionTo(ORDER_ID, OrderStatus.NEW))
                .isInstanceOf(NoOrderFoundException.class);
    }

    private Order order(OrderStatus state) {
        return Order.builder().id(ORDER_ID).state(state).build();
    }
}
