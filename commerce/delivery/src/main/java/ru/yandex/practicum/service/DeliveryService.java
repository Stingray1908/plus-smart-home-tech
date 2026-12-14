package ru.yandex.practicum.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.resource.beans.container.internal.CdiBeanContainerDelayedAccessImpl;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ru.yandex.practicum.Addresses;
import ru.yandex.practicum.api.OrderServiceApi;
import ru.yandex.practicum.api.WarehouseServiceApi;
import ru.yandex.practicum.dto.*;
import ru.yandex.practicum.entity.Delivery;
import ru.yandex.practicum.exception.NoDeliveryFoundException;
import ru.yandex.practicum.exception.NotEnoughInfoInOrderToCalculateException;
import ru.yandex.practicum.repository.DeliveryRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

    private static final BigDecimal BASE_RATE = new BigDecimal("5.00");
    private static final BigDecimal FRAGILE_MULTIPLIER = new BigDecimal("1.20");
    private static final BigDecimal WEIGHT_RATE_PER_KG = new BigDecimal("0.30");
    private static final BigDecimal VOLUME_RATE_PER_CUBIC_METER = new BigDecimal("0.20");
    private static final BigDecimal DIFFERENT_STREET_MULTIPLIER = new BigDecimal("1.20");


    public DeliveryDto saveDelivery(DeliveryDto dto) {
        UUID orderId = dto.getOrderId();
        if (orderId == null) {
            throw new IllegalArgumentException("orderId обязателен");
        }

        Delivery entity;
        if (dto.getDeliveryId() != null) {
            entity = deliveryRepository.findById(dto.getDeliveryId())
                    .orElseThrow(() -> new IllegalArgumentException("Доставка не найдена: " + dto.getDeliveryId()));
            log.info("Обновление доставки с ID {}", dto.getDeliveryId());
        } else {
            entity = new Delivery();
            log.info("Создание новой доставки (ID будет присвоен БД)");
        }

        fillAddress(entity, dto.getFromAddress(), true);
        fillAddress(entity, dto.getToAddress(), false);
        entity.setOrderId(orderId);

        if (dto.getDeliveryState() != null) {
            entity.setDeliveryState(dto.getDeliveryState());
        }

        Delivery saved = deliveryRepository.save(entity);
        log.info("Доставка сохранена. ID: {}, Заказ: {}", saved.getId(), saved.getOrderId());

        return toDto(saved);
    }

    public DeliveryDto markDeliverySuccessful(UUID orderId) {
        if (orderId == null) {
            throw new IllegalArgumentException("orderId обязателен");
        }

        List<Delivery> deliveries = findByOrder(orderId);

        Delivery delivery = deliveries.getFirst();
        if (delivery.getDeliveryState() == DeliveryState.DELIVERED) {
            log.warn("Попытка повторно установить DELIVERED для доставки ID={}", delivery.getId());
            return toDto(delivery);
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

        return toDto(delivery);
    }

    public DeliveryDto markDeliveryFailed(UUID orderId) {
        if (orderId == null) {
            throw new IllegalArgumentException("orderId обязателен");
        }

        List<Delivery> deliveries = findByOrder(orderId);

        Delivery delivery = deliveries.getFirst();
        if (delivery.getDeliveryState() == DeliveryState.FAILED) {
            log.info("Доставка заказа {} уже в статусе FAILED", orderId);
            return toDto(delivery);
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

        return toDto(delivery);
    }

    public DeliveryDto markDeliveryPicked(UUID orderId) {
        if (orderId == null) {
            throw new IllegalArgumentException("orderId обязателен");
        }

        List<Delivery> deliveries = findByOrder(orderId);

        Delivery delivery = deliveries.getFirst();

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

        return toDto(delivery);
    }

    public BigDecimal calculateCost(OrderDto orderDto) {
        if (orderDto.getOrderId() == null) {
            throw new IllegalArgumentException("orderId обязателен для расчёта стоимости");
        }

        List<Delivery> deliveries = findByOrder(orderDto.getOrderId());
        checkDeliveriesSize(deliveries, orderDto.getOrderId());

        Delivery delivery = deliveries.getFirst();
        log.debug("Найдена доставка ID: {} для заказа ID: {}", delivery.getId(), orderDto.getOrderId());

        String warehouseLocation = delivery.getFromCity();
        String fromStreet = delivery.getFromStreet();
        String toStreet = delivery.getToStreet();

        Addresses address = Addresses.getAddress(warehouseLocation);
        BigDecimal warehouseMultiplier = (address == Addresses.ADDRESS_1) ? BigDecimal.ONE : BigDecimal.TWO;

        BigDecimal currentSum = BASE_RATE
                .add(BASE_RATE.multiply(warehouseMultiplier));
        log.debug("Коэффициент склада ({}): множитель {}, итог {}", warehouseLocation, warehouseMultiplier, currentSum);

        boolean isFragile = Boolean.TRUE.equals(orderDto.getFragile());
        if (isFragile) {
            currentSum = currentSum.multiply(FRAGILE_MULTIPLIER);
        }
        log.debug("Учёт хрупкости ({}): итог {}", isFragile, currentSum);

        double weightDouble = orderDto.getDeliveryWeight();
        BigDecimal weight = BigDecimal.valueOf(weightDouble);
        BigDecimal weightCost = weight.multiply(WEIGHT_RATE_PER_KG);
        currentSum = currentSum.add(weightCost);
        log.debug("Учёт веса ({} кг): стоимость {}, итог {}", weight, weightCost, currentSum);

        double volumeDouble = orderDto.getDeliveryVolume();
        BigDecimal volume = BigDecimal.valueOf(volumeDouble);
        BigDecimal volumeCost = volume.multiply(VOLUME_RATE_PER_CUBIC_METER);
        currentSum = currentSum.add(volumeCost);
        log.debug("Учёт объёма ({} м³): стоимость {}, итог {}", volume, volumeCost, currentSum);

        if (fromStreet != null && toStreet != null) {
            if (!fromStreet.equalsIgnoreCase(toStreet)) {
                log.debug("Улицы разные (Склад: {}, Клиент: {}). Добавляем коэффициент.", fromStreet, toStreet);

                currentSum = currentSum.multiply(DIFFERENT_STREET_MULTIPLIER);
            } else {
                log.debug("Улицы совпадают ({}). Коэффициент не применяется.", fromStreet);
            }
        } else {
            log.warn("Одна из улиц не заполнена (Склад: '{}', Клиент: '{}'). Применяем коэффициент за дальнюю доставку.",
                    fromStreet, toStreet);

            currentSum = currentSum.multiply(DIFFERENT_STREET_MULTIPLIER);
        }

        log.info("Расчёт стоимости доставки для заказа {} завершён. Итоговая стоимость: {}", orderDto.getOrderId(), currentSum);
        return currentSum;
    }

    private List<Delivery> findByOrder (UUID uuid) {
        List<Delivery> deliveries = deliveryRepository.findByOrderId(uuid);
        if (deliveries.isEmpty()) {
            log.warn("Не найдена доставка для заказа {}", uuid);
            throw new NotEnoughInfoInOrderToCalculateException(
                    "Доставка для заказа не найдена",
                    "Не удалось рассчитать стоимость: для заказа не создана доставка",
                    404,
                    null
            );
        }
        return deliveries;
    }

    private void checkDeliveriesSize(List<Delivery> deliveries, UUID uuid ) {
        if (deliveries.size() > 1) {
            String deliveryIds = deliveries.stream()
                    .map(Delivery::getId)
                    .map(UUID::toString)
                    .collect(Collectors.joining(", "));
            log.error("Обнаружено {} доставок для заказа {}: {}. Ожидается ровно одна.",
                    deliveries.size(), uuid, deliveryIds);
            throw new IllegalStateException(
                    "Для заказа " + uuid + " найдено более одной доставки: " + deliveryIds
            );
        }
    }


    private void fillAddress(Delivery entity, AddressDto address, boolean isFrom) {
        if (address == null) return;
        if (isFrom) {
            entity.setFromCountry(address.getCountry());
            entity.setFromCity(address.getCity());
            entity.setFromStreet(address.getStreet());
            entity.setFromHouse(address.getHouse());
            entity.setFromFlat(address.getFlat());
        } else {
            entity.setToCountry(address.getCountry());
            entity.setToCity(address.getCity());
            entity.setToStreet(address.getStreet());
            entity.setToHouse(address.getHouse());
            entity.setToFlat(address.getFlat());
        }
    }

    private DeliveryDto toDto(Delivery e) {
        AddressDto fromAddr = AddressDto.builder()
                .country(e.getFromCountry())
                .city(e.getFromCity())
                .street(e.getFromStreet())
                .house(e.getFromHouse())
                .flat(e.getFromFlat())
                .build();

        AddressDto toAddr = AddressDto.builder()
                .country(e.getToCountry())
                .city(e.getToCity())
                .street(e.getToStreet())
                .house(e.getToHouse())
                .flat(e.getToFlat())
                .build();

        return DeliveryDto.builder()
                .deliveryId(e.getId())
                .fromAddress(fromAddr)
                .toAddress(toAddr)
                .orderId(e.getOrderId())
                .deliveryState(e.getDeliveryState())
                .build();
    }
}
