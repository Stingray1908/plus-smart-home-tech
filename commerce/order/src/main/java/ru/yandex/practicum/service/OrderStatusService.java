package ru.yandex.practicum.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.dto.OrderStatus;
import ru.yandex.practicum.entity.Order;
import ru.yandex.practicum.exception.NoOrderFoundException;
import ru.yandex.practicum.repository.OrderRepository;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderStatusService {

    private final OrderRepository orderRepository;

    /**
     * Переход статуса по id: загружает заказ и делегирует переходу по сущности.
     * Удобен, когда вызывающий код не держит Order в руках.
     */
    @Transactional
    public void transitionTo(UUID orderId, OrderStatus newStatus) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoOrderFoundException("Заказ не найден: " + orderId, 404));
        transitionTo(order, newStatus);
    }

    /**
     * Переход статуса для уже загруженной сущности: валидация по правилам енама + присвоение.
     * Внутри внешней транзакции обновляет тот же managed-объект.
     */
    @Transactional
    public void transitionTo(Order order, OrderStatus newStatus) {
        if (order == null) {
            throw new IllegalArgumentException("Заказ не найден: сущность Order не задана");
        }

        OrderStatus current = order.getState();
        if (!current.canTransitionTo(newStatus)) {
            throw new IllegalStateException(
                    "Недопустимый переход статуса: из " + current + " в " + newStatus
            );
        }

        order.setState(newStatus);
        orderRepository.save(order);
    }
}
