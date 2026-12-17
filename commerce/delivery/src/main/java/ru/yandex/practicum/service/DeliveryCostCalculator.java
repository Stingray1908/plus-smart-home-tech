package ru.yandex.practicum.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.Addresses;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.entity.Delivery;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Расчёт стоимости доставки.
 * <p>
 * Формула: базовая ставка (5.00), умноженная на множитель склада (ADDRESS_1 — ×1, иначе ×2),
 * затем надбавка за хрупкость (×1.2), за вес (0.30 за кг) и объём (0.20 за м³),
 * и при разных улицах склада и клиента — множитель ×1.2.
 * </p>
 * <p>
 * Коэффициенты зафиксированы константами — их изменение допустимо только вместе
 * с изменением требований. Промежуточные значения не округляются: округление
 * до копеек выполняется один раз для итоговой суммы (HALF_UP, scale = 2),
 * чтобы не накапливать ошибку.
 * </p>
 * <p>
 * Если город склада не известен {@link Addresses#getAddress(String)}, применяется
 * максимальный множитель ×2 (доставка «издалека»).
 * </p>
 */
@Slf4j
@Component
public class DeliveryCostCalculator {

    private static final BigDecimal BASE_RATE = new BigDecimal("5.00");
    private static final BigDecimal FRAGILE_MULTIPLIER = new BigDecimal("1.20");
    private static final BigDecimal WEIGHT_RATE_PER_KG = new BigDecimal("0.30");
    private static final BigDecimal VOLUME_RATE_PER_CUBIC_METER = new BigDecimal("0.20");
    private static final BigDecimal DIFFERENT_STREET_MULTIPLIER = new BigDecimal("1.20");

    /**
     * Рассчитывает стоимость доставки по заказу.
     *
     * @param delivery доставка (оттуда берутся адрес склада и улицы)
     * @param orderDto заказ (хрупкость, вес, объём)
     * @return итоговая стоимость, всегда 2 знака после запятой
     */
    public BigDecimal calculateCost(Delivery delivery, OrderDto orderDto) {
        String warehouseLocation = delivery.getFromCity();
        String fromStreet = delivery.getFromStreet();
        String toStreet = delivery.getToStreet();

        BigDecimal currentSum = applyWarehouseMultiplier(warehouseLocation);
        currentSum = applyFragile(currentSum, orderDto);
        currentSum = applyWeight(currentSum, orderDto);
        currentSum = applyVolume(currentSum, orderDto);
        currentSum = applyStreetMultiplier(currentSum, fromStreet, toStreet);

        BigDecimal result = currentSum.setScale(2, RoundingMode.HALF_UP);

        log.info("Расчёт стоимости доставки для заказа {} завершён. Итоговая стоимость: {}",
                orderDto.getOrderId(), result);
        return result;
    }

    /**
     * Применяет базовую ставку и множитель склада.
     * Неизвестный адрес склада трактуется как дальняя доставка (×2).
     */
    private BigDecimal applyWarehouseMultiplier(String warehouseLocation) {
        Addresses address = Addresses.getAddress(warehouseLocation);
        BigDecimal warehouseMultiplier = (address == Addresses.ADDRESS_1) ? BigDecimal.ONE : BigDecimal.TWO;

        BigDecimal sum = BASE_RATE.add(BASE_RATE.multiply(warehouseMultiplier));
        log.debug("Коэффициент склада ({}): множитель {}, итог {}", warehouseLocation, warehouseMultiplier, sum);
        return sum;
    }

    /**
     * Надбавка за хрупкий груз (×1.2). Отсутствие признака трактуется как «не хрупкий».
     */
    private BigDecimal applyFragile(BigDecimal sum, OrderDto orderDto) {
        boolean isFragile = Boolean.TRUE.equals(orderDto.getFragile());
        if (isFragile) {
            sum = sum.multiply(FRAGILE_MULTIPLIER);
        }
        log.debug("Учёт хрупкости ({}): итог {}", isFragile, sum);
        return sum;
    }

    /**
     * Стоимость по весу заказа: 0.30 за каждый кг.
     */
    private BigDecimal applyWeight(BigDecimal sum, OrderDto orderDto) {
        BigDecimal weight = BigDecimal.valueOf(orderDto.getDeliveryWeight());
        BigDecimal weightCost = weight.multiply(WEIGHT_RATE_PER_KG);
        log.debug("Учёт веса ({} кг): стоимость {}, итог {}", weight, weightCost, sum.add(weightCost));
        return sum.add(weightCost);
    }

    /**
     * Стоимость по объёму заказа: 0.20 за каждый кубический метр.
     */
    private BigDecimal applyVolume(BigDecimal sum, OrderDto orderDto) {
        BigDecimal volume = BigDecimal.valueOf(orderDto.getDeliveryVolume());
        BigDecimal volumeCost = volume.multiply(VOLUME_RATE_PER_CUBIC_METER);
        log.debug("Учёт объёма ({} м³): стоимость {}, итог {}", volume, volumeCost, sum.add(volumeCost));
        return sum.add(volumeCost);
    }

    /**
     * Множитель за разные улицы склада и клиента (×1.2).
     * Незаполненная улица трактуется как «разные» — применяется множитель.
     */
    private BigDecimal applyStreetMultiplier(BigDecimal sum, String fromStreet, String toStreet) {
        if (fromStreet != null && toStreet != null && fromStreet.equalsIgnoreCase(toStreet)) {
            log.debug("Улицы совпадают ({}). Коэффициент не применяется.", fromStreet);
            return sum;
        }
        log.debug("Улицы разные или не заполнены (Склад: '{}', Клиент: '{}'). Применяем коэффициент.",
                fromStreet, toStreet);
        return sum.multiply(DIFFERENT_STREET_MULTIPLIER);
    }
}
