package ru.yandex.practicum.service;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.mapper.PaymentMapper;
import ru.yandex.practicum.api.OrderServiceApi;
import ru.yandex.practicum.api.StoreServiceApi;
import ru.yandex.practicum.dto.OrderDto;
import ru.yandex.practicum.dto.PaymentDto;
import ru.yandex.practicum.dto.ProductDto;
import ru.yandex.practicum.entity.Payment;
import ru.yandex.practicum.entity.PaymentStatus;
import ru.yandex.practicum.repository.PaymentRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentServiceImpl implements PaymentService {

    private static final BigDecimal VAT_RATE = new BigDecimal("0.10");

    private final StoreServiceApi storeServiceApi;
    private final PaymentRepository paymentRepository;
    private final OrderServiceApi orderServiceApi;
    private final PaymentMapper paymentMapper;

    @Override
    public BigDecimal calculateProducts(OrderDto dto) {
        if (dto.getProducts() == null || dto.getProducts().isEmpty()) {
            return BigDecimal.ZERO;
        }

        List<UUID> productIds = List.copyOf(dto.getProducts().keySet());
        List<ProductDto> products = storeServiceApi.getProductsByIds(productIds);

        Map<UUID, ProductDto> productMap = products.stream()
                .collect(Collectors.toMap(ProductDto::getProductId, Function.identity()));

        BigDecimal total = BigDecimal.ZERO;

        for (var entry : dto.getProducts().entrySet()) {
            UUID productId = entry.getKey();
            Long quantity = entry.getValue();

            ProductDto product = productMap.get(productId);
            if (product == null) {
                throw new IllegalStateException("Не удалось получить продукт id=" + productId);
            }
            if (product.getPrice() == null) {
                throw new IllegalStateException("Продукт id=" + productId + " не содержит цены");
            }

            total = total.add(product.getPrice().multiply(BigDecimal.valueOf(quantity)));
        }

        return total;
    }

    @Override
    public BigDecimal calculateTotalCost(OrderDto orderDto) {
        BigDecimal productsTotal = calculateProducts(orderDto);

        BigDecimal vat = productsTotal.multiply(VAT_RATE);
        BigDecimal deliveryTotal = (orderDto.getDeliveryPrice() != null)
                ? orderDto.getDeliveryPrice()
                : BigDecimal.ZERO;

        BigDecimal finalTotal = productsTotal.add(vat).add(deliveryTotal);

        log.debug("Расчёт полной стоимости: товары={}, НДС={}, доставка={}, итого={}",
                productsTotal, vat, deliveryTotal, finalTotal);

        return finalTotal;
    }

    @Override
    @Transactional
    public PaymentDto createPayment(OrderDto orderDto) {
        BigDecimal productTotal = calculateProducts(orderDto);

        BigDecimal deliveryPrice = orderDto.getDeliveryPrice();
        BigDecimal taxAmount = productTotal.multiply(VAT_RATE);
        BigDecimal totalAmount = orderDto.getTotalPrice();

        log.info("Создание платежа для заказа {}. Товары: {}, Доставка: {}, Налог: {}, Итого: {}",
                orderDto.getOrderId(), productTotal, deliveryPrice, taxAmount, totalAmount);

        Payment payment = Payment.builder()
                .orderId(orderDto.getOrderId())
                .shoppingCartId(orderDto.getShoppingCartId())
                .productTotal(productTotal)
                .deliveryPrice(deliveryPrice)
                .taxAmount(taxAmount)
                .totalAmount(totalAmount)
                .status(PaymentStatus.PENDING)
                .build();

        paymentRepository.save(payment);
        return paymentMapper.toDto(payment);
    }

    @Override
    @Transactional
    public PaymentDto markPaymentSuccess(UUID paymentId) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new IllegalArgumentException("Платёж не найден"));

        payment.setStatus(PaymentStatus.SUCCESS);
        paymentRepository.save(payment);

        try {
            orderServiceApi.markOrderPaymentAsPaid(payment.getOrderId());
            log.info("Статус заказа успешно обновлён в order-service для orderId={}", payment.getOrderId());
        } catch (FeignException e) {
            log.error("Не удалось уведомить сервис заказов об успешной оплате. Платёж: {}, Ошибка: {}",
                    paymentId, e.getMessage());
            throw new IllegalStateException("Платёж успешен, но сервис заказов недоступен", e);
        }

        return paymentMapper.toDto(payment);
    }

    @Override
    @Transactional
    public PaymentDto markPaymentFailed(UUID paymentId) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new IllegalArgumentException("Платёж не найден"));

        payment.setStatus(PaymentStatus.FAILED);
        paymentRepository.save(payment);

        try {
            orderServiceApi.markOrderPaymentAsFailed(payment.getOrderId());
            log.info("Статус заказа обновлен на FAILED в order-service для orderId={}", payment.getOrderId());
        } catch (FeignException e) {
            log.error("Не удалось уведомить сервис заказов о неудачной оплате. Платёж: {}, Ошибка: {}",
                    paymentId, e.getMessage());
            throw new IllegalStateException("Платёж провален, но сервис заказов недоступен", e);
        }

        return paymentMapper.toDto(payment);
    }
}
