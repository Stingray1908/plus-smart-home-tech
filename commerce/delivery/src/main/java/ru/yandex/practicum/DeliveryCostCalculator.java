package ru.yandex.practicum;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.entity.Delivery;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Slf4j
@Component
public class DeliveryCostCalculator {

    private static final BigDecimal BASE_RATE = new BigDecimal("5.00");
    private static final BigDecimal FRAGILE_MULTIPLIER = new BigDecimal("1.20");
    private static final BigDecimal WEIGHT_RATE_PER_KG = new BigDecimal("0.30");
    private static final BigDecimal VOLUME_RATE_PER_CUBIC_METER = new BigDecimal("0.20");
    private static final BigDecimal DIFFERENT_STREET_MULTIPLIER = new BigDecimal("1.20");

    public BigDecimal calculateCost(Delivery delivery, OrderDto orderDto) {
        String warehouseLocation = delivery.getFromCity();
        String fromStreet = delivery.getFromStreet();
        String toStreet = delivery.getToStreet();

        Addresses address = Addresses.getAddress(warehouseLocation);
        BigDecimal warehouseMultiplier = (address == Addresses.ADDRESS_1) ? BigDecimal.ONE : BigDecimal.TWO;

        BigDecimal currentSum = BASE_RATE.add(BASE_RATE.multiply(warehouseMultiplier));
        log.debug("Коэффициент склада ({}): множитель {}, итог {}", warehouseLocation, warehouseMultiplier, currentSum);

        currentSum = applyFragile(currentSum, orderDto);
        currentSum = applyWeight(currentSum, orderDto);
        currentSum = applyVolume(currentSum, orderDto);
        currentSum = applyStreetMultiplier(currentSum, fromStreet, toStreet);

        log.info("Расчёт стоимости доставки для заказа {} завершён. Итоговая стоимость: {}",
                orderDto.getOrderId(), currentSum);
        return currentSum;
    }

    private BigDecimal applyFragile(BigDecimal sum, OrderDto orderDto) {
        boolean isFragile = Boolean.TRUE.equals(orderDto.getFragile());
        if (isFragile) {
            sum = sum.multiply(FRAGILE_MULTIPLIER);
        }
        log.debug("Учёт хрупкости ({}): итог {}", isFragile, sum);
        return sum;
    }

    private BigDecimal applyWeight(BigDecimal sum, OrderDto orderDto) {
        BigDecimal weight = BigDecimal.valueOf(orderDto.getDeliveryWeight());
        BigDecimal weightCost = weight.multiply(WEIGHT_RATE_PER_KG);
        log.debug("Учёт веса ({} кг): стоимость {}, итог {}", weight, weightCost, sum.add(weightCost));
        return sum.add(weightCost);
    }

    private BigDecimal applyVolume(BigDecimal sum, OrderDto orderDto) {
        BigDecimal volume = BigDecimal.valueOf(orderDto.getDeliveryVolume());
        BigDecimal volumeCost = volume.multiply(VOLUME_RATE_PER_CUBIC_METER);
        log.debug("Учёт объёма ({} м³): стоимость {}, итог {}", volume, volumeCost, sum.add(volumeCost));
        return sum.add(volumeCost);
    }

    private BigDecimal applyStreetMultiplier(BigDecimal sum, String fromStreet, String toStreet) {
        if (fromStreet != null && toStreet != null && fromStreet.equalsIgnoreCase(toStreet)) {
            log.debug("Улицы совпадают ({}). Коэффициент не применяется.", fromStreet);
            return sum;
        }
        log.debug("Улицы разные или не заполнены (Склад: '{}', Клиент: '{}'). Применяем коэффициент.",
                fromStreet, toStreet);

        BigDecimal currentSum = sum.multiply(DIFFERENT_STREET_MULTIPLIER);
        return currentSum.setScale(2, RoundingMode.HALF_UP);
    }
}
