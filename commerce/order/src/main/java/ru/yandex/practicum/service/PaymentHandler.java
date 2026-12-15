package ru.yandex.practicum.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import ru.yandex.practicum.api.PaymentServiceApi;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.dto.PaymentDto;

import java.math.BigDecimal;

@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentHandler {

    private final PaymentServiceApi paymentServiceApi;

    /** Создание платежа. Бросает исключение, если сервис вернул ошибку или не вернул paymentId. */
    public PaymentDto createPayment(OrderDto orderDto) {
        ResponseEntity<PaymentDto> response = paymentServiceApi.createPayment(orderDto);
        if (!response.getStatusCode().is2xxSuccessful()) {
            log.error("Сервис оплаты вернул ошибку при создании платежа: {}", response.getStatusCode());
            throw new IllegalStateException("Не удалось создать платёж в сервисе оплаты");
        }
        PaymentDto paymentDto = response.getBody();
        if (paymentDto == null) {
            throw new IllegalArgumentException("Пустой ответ от сервиса оплаты");
        }
        if (paymentDto.getPaymentId() == null) {
            throw new IllegalStateException("Платёж создан, но не вернул paymentId");
        }
        return paymentDto;
    }

    /** Расчёт стоимости товаров. */
    public BigDecimal calculateProductCost(OrderDto requestDto) {
        ResponseEntity<BigDecimal> response = paymentServiceApi.calculateProductCost(requestDto);
        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new IllegalStateException(
                    "Не удалось рассчитать стоимость товаров: сервис вернул статус " + response.getStatusCode()
            );
        }
        return response.getBody();
    }

    /** Расчёт итоговой суммы заказа. */
    public BigDecimal calculateTotalCost(OrderDto requestDto) {
        ResponseEntity<BigDecimal> response = paymentServiceApi.calculateTotalCost(requestDto);
        if (!response.getStatusCode().is2xxSuccessful()) {
            throw new IllegalStateException("Сервис оплаты не смог рассчитать сумму");
        }
        BigDecimal totalAmount = response.getBody();
        if (totalAmount == null) {
            throw new IllegalArgumentException("Пустой ответ от сервиса оплаты");
        }
        return totalAmount;
    }
}
