package ru.yandex.practicum.mapper;

import org.springframework.stereotype.Component;
import ru.yandex.practicum.dto.PaymentDto;
import ru.yandex.practicum.entity.Payment;

/**
 * Маппинг между сущностью Payment и DTO.
 * Отдельный класс, чтобы не смешивать маппинг с бизнес-логикой сервиса.
 */
@Component
public class PaymentMapper {

    /**
     * Формирует PaymentDto из сущности Payment.
     */
    public PaymentDto toDto(Payment payment) {
        if (payment == null) {
            return null;
        }
        return PaymentDto.builder()
                .paymentId(payment.getId())
                .totalPayment(payment.getTotalAmount())
                .deliveryTotal(payment.getDeliveryPrice())
                .feeTotal(payment.getTaxAmount())
                .build();
    }
}
