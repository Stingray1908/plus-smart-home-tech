package ru.yandex.practicum.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RestController;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.dto.PaymentDto;
import ru.yandex.practicum.service.PaymentService;

import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class PaymentController implements PaymentApi {

    private final PaymentService paymentService;

    @Override
    public PaymentDto createPayment(OrderDto request) {
        return paymentService.createPayment(request);
    }

    @Override
    public BigDecimal calculateTotalCost(OrderDto orderDto) {
        return paymentService.calculateTotalCost(orderDto);
    }

    @Override
    public BigDecimal calculateProductCost(OrderDto orderDto) {
        return paymentService.calculateProducts(orderDto);
    }

    @Override
    public PaymentDto simulateSuccessPayment(UUID paymentId) {
        return paymentService.markPaymentSuccess(paymentId);
    }

    @Override
    public PaymentDto simulateFailedPayment(UUID paymentId) {
        return paymentService.markPaymentFailed(paymentId);
    }
}
