package ru.yandex.practicum.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import ru.yandex.practicum.DeliveryCostCalculator;
import ru.yandex.practicum.DeliveryMapper;
import ru.yandex.practicum.api.OrderServiceApi;
import ru.yandex.practicum.api.WarehouseServiceApi;
import ru.yandex.practicum.dto.*;
import ru.yandex.practicum.entity.Delivery;
import ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException;
import ru.yandex.practicum.repository.DeliveryRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class DeliveryService {

    private final DeliveryRepository deliveryRepository;
    private final WarehouseServiceApi warehouseServiceApi;
    private final OrderServiceApi orderServiceApi;
    private final DeliveryMapper deliveryMapper;
    private final DeliveryCostCalculator deliveryCostCalculator;

    public DeliveryDto saveDelivery(DeliveryDto dto) {
        UUID orderId = dto.getOrderId();
        requireOrderId(orderId, "сохранения доставки");

        Delivery entity;
        if (dto.getDeliveryId() != null) {
            entity = deliveryRepository.findById(dto.getDeliveryId())
                    .orElseThrow(() -> new IllegalArgumentException("Доставка не найдена: " + dto.getDeliveryId()));
            log.info("Обновление доставки с ID {}", dto.getDeliveryId());
            deliveryMapper.updateEntity(entity, dto);
        } else {
            entity = deliveryMapper.toEntity(dto);
            log.info("Создание новой доставки (ID будет присвоен БД)");
        }

        Delivery saved = deliveryRepository.save(entity);
        log.info("Доставка сохранена. ID: {}, Заказ: {}", saved.getId(), saved.getOrderId());

        return deliveryMapper.toDto(saved);
    }

    public DeliveryDto markDeliverySuccessful(UUID orderId) {
        requireOrderId(orderId, "установки статуса DELIVERED");

        Delivery delivery = findSingleDelivery(orderId);

        if (delivery.getDeliveryState() == DeliveryState.DELIVERED) {
            log.warn("Попытка повторно установить DELIVERED для доставки ID={}", delivery.getId());
            return deliveryMapper.toDto(delivery);
        }

        delivery.setDeliveryState(DeliveryState.DELIVERED);
        delivery = deliveryRepository.save(delivery);
        log.info("Доставка заказа {} переведена в DELIVERED", orderId);

        try {
            orderServiceApi.handleDelivery(orderId);
            log.info("Статус заказа {} успешно обновлён в order-service: DELIVERED", orderId);
        } catch (FeignException e) {
            log.error("Не удалось обновить статус заказа в order-service для orderId={}", orderId, e);
            throw e;
        }

        return deliveryMapper.toDto(delivery);
    }

    public DeliveryDto markDeliveryFailed(UUID orderId) {
        requireOrderId(orderId, "установки статуса FAILED");

        Delivery delivery = findSingleDelivery(orderId);

        if (delivery.getDeliveryState() == DeliveryState.FAILED) {
            log.info("Доставка заказа {} уже в статусе FAILED", orderId);
            return deliveryMapper.toDto(delivery);
        }

        delivery.setDeliveryState(DeliveryState.FAILED);
        delivery = deliveryRepository.save(delivery);
        log.info("Доставка заказа {} переведена в FAILED", orderId);

        try {
            orderServiceApi.handleDeliveryFailed(orderId);
            log.info("Статус заказа {} успешно обновлён в order-service: DELIVERY_FAILED", orderId);
        } catch (FeignException e) {
            log.error("Не удалось обновить статус заказа в order-service для orderId={}", orderId, e);
            throw e;
        }

        return deliveryMapper.toDto(delivery);
    }

    public DeliveryDto markDeliveryPicked(UUID orderId) {
        requireOrderId(orderId, "перевода доставки в IN_PROGRESS");

        Delivery delivery = findSingleDelivery(orderId);

        if (delivery.getDeliveryState() != DeliveryState.DELIVERED
                && delivery.getDeliveryState() != DeliveryState.CANCELLED
                && delivery.getDeliveryState() != DeliveryState.FAILED) {
            delivery.setDeliveryState(DeliveryState.IN_PROGRESS);
            delivery = deliveryRepository.save(delivery);
            log.info("Доставка заказа {} переведена в IN_PROGRESS", orderId);
        } else {
            log.warn("Доставка уже в финальном статусе {}, доставка не обновляется, но продолжаем по цепочке",
                    delivery.getDeliveryState());
        }

        try {
            orderServiceApi.handleAssembly(orderId);
            log.info("Заказ {} успешно переведён в статус ASSEMBLED", orderId);
        } catch (FeignException e) {
            log.error("Не удалось обновить статус заказа в order-service для orderId={}", orderId, e);
            throw e;
        }

        ShippedToDeliveryRequest request = new ShippedToDeliveryRequest(orderId, delivery.getId());
        try {
            warehouseServiceApi.markOrderShipped(request);
            log.info("Заказ {} и доставка {} связаны на складе", orderId, delivery.getId());
        } catch (FeignException e) {
            log.error("Не удалось связать заказ {} с доставкой {} на складе", orderId, delivery.getId(), e);
            throw e;
        }

        return deliveryMapper.toDto(delivery);
    }

    public BigDecimal calculateCost(OrderDto orderDto) {
        requireOrderId(orderDto.getOrderId(), "расчёта стоимости доставки");

        Delivery delivery = findSingleDelivery(orderDto.getOrderId());
        log.debug("Найдена доставка ID: {} для заказа ID: {}", delivery.getId(), orderDto.getOrderId());

        return deliveryCostCalculator.calculateCost(delivery, orderDto);
    }

    private void requireOrderId(UUID orderId, String operation) {
        if (orderId == null) {
            log.warn("orderId отсутствует при попытке {}", operation);
            throw new IllegalArgumentException("orderId обязателен");
        }
    }

    private Delivery findSingleDelivery(UUID orderId) {
        List<Delivery> deliveries = deliveryRepository.findByOrderId(orderId);
        if (deliveries.isEmpty()) {
            log.warn("Не найдена доставка для заказа {}", orderId);
            throw new NotEnoughInfoInOrderToCalculateException(
                    "Доставка для заказа не найдена",
                    "Не удалось рассчитать стоимость: для заказа не создана доставка",
                    404,
                    null
            );
        }
        if (deliveries.size() > 1) {
            String deliveryIds = deliveries.stream()
                    .map(Delivery::getId)
                    .map(UUID::toString)
                    .collect(Collectors.joining(", "));
            log.error("Обнаружено {} доставок для заказа {}: {}. Ожидается ровно одна.",
                    deliveries.size(), orderId, deliveryIds);
            throw new IllegalStateException(
                    "Для заказа " + orderId + " найдено более одной доставки: " + deliveryIds
            );
        }
        return deliveries.getFirst();
    }
}
