package ru.yandex.practicum.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.dto.*;
import ru.yandex.practicum.entity.OrderBooking;
import ru.yandex.practicum.entity.WarehouseStock;
import ru.yandex.practicum.exception.ProductInShoppingCartLowQuantityInWarehouse;
import ru.yandex.practicum.exception.SpecifiedProductAlreadyInWarehouseException;
import ru.yandex.practicum.mapper.WarehouseStockMapper;
import ru.yandex.practicum.repository.OrderBookingRepository;
import ru.yandex.practicum.repository.WarehouseStockRepository;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class WarehouseServiceImpl implements WarehouseService {

    private static final String[] ADDRESSES = {"ADDRESS_1", "ADDRESS_2"};
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CURRENT_ADDRESS = ADDRESSES[RANDOM.nextInt(ADDRESSES.length)];
    private static final BookedProductsDto EMPTY_DTO = new BookedProductsDto(0, 0, false);

    private final WarehouseStockRepository warehouseStockRepository;
    private final OrderBookingRepository orderBookingRepository;
    private final WarehouseStockMapper warehouseStockMapper;

    public BookedProductsDto checkCart(ShoppingCartDto cart) {
        return validateAndCalculate(cart.getProducts()).dto();
    }

    @Transactional
    public BookedProductsDto assembleOrder(AssemblyProductsForOrderRequest request) {
        if (request.getOrderId() == null) throw new IllegalArgumentException("orderId is required");
        if (request.getProducts() == null || request.getProducts().isEmpty())
            throw new IllegalArgumentException("products map must be non-empty");

        ValidationResult result = validateAndCalculate(request.getProducts());
        List<OrderBooking> bookings = new ArrayList<>();

        for (var entry : request.getProducts().entrySet()) {
            WarehouseStock stock = result.stockMap().get(entry.getKey());
            stock.setQuantity(stock.getQuantity() - entry.getValue());
            bookings.add(OrderBooking.builder()
                    .orderId(request.getOrderId())
                    .productId(entry.getKey())
                    .quantity(entry.getValue())
                    .bookedAt(Instant.now())
                    .build());
        }

        warehouseStockRepository.saveAll(result.stockMap().values());
        orderBookingRepository.saveAll(bookings);
        return result.dto();
    }

    @Transactional
    public void addProductToWarehouse(NewProductInWarehouseRequest request) {
        if (warehouseStockRepository.existsByProductId(request.getProductId())) {
            throw new SpecifiedProductAlreadyInWarehouseException(
                    "Product with id " + request.getProductId() + " is already registered in warehouse",
                    "Товар с таким идентификатором уже зарегистрирован на складе", 400, null);
        }
        warehouseStockRepository.save(warehouseStockMapper.toEntity(request));
    }

    @Transactional
    public void markOrderAsShipped(UUID orderId, UUID deliveryId) {
        if (orderId == null || deliveryId == null)
            throw new IllegalArgumentException("orderId и deliveryId обязательны");

        List<OrderBooking> bookings = orderBookingRepository.findByOrderId(orderId);
        if (bookings.isEmpty()) throw lowQuantity("Нет бронированных товаров для заказа: " + orderId);

        bookings.forEach(booking -> booking.setDeliveryId(deliveryId));
    }

    public AddressDto getWarehouseAddress() {
        return AddressDto.builder()
                .country(CURRENT_ADDRESS).city(CURRENT_ADDRESS).street(CURRENT_ADDRESS)
                .house(CURRENT_ADDRESS).flat(CURRENT_ADDRESS)
                .build();
    }

    @Transactional
    public void addQuantityToWarehouse(UUID productId, Long quantity) {
        if (quantity == null || quantity <= 0) throw new IllegalArgumentException("Quantity must be positive");

        WarehouseStock stock = warehouseStockRepository.findByProductId(productId)
                .orElseThrow(() -> lowQuantity("Product not found in warehouse: " + productId));
        stock.setQuantity(stock.getQuantity() + quantity);
    }

    @Transactional
    public void returnProducts(Map<UUID, Long> products) {
        if (products == null || products.isEmpty()) {
            log.warn("Получена пустая карта возвратов");
            return;
        }

        Map<UUID, Long> validReturns = products.entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        if (validReturns.isEmpty()) {
            log.info("Нет валидных возвратов для обработки");
            return;
        }

        Map<UUID, WarehouseStock> stockMap = loadStocks(validReturns.keySet());
        validReturns.forEach((productId, quantity) -> {
            WarehouseStock stock = stockMap.get(productId);
            if (stock == null) throw new IllegalArgumentException("Товар не найден на складе: productId=" + productId);
            stock.setQuantity(stock.getQuantity() + quantity);
            log.info("Возврат товара {}: +{} шт. Новый остаток: {}", productId, quantity, stock.getQuantity());
        });
    }

    private ValidationResult validateAndCalculate(Map<UUID, Long> products) {
        if (products.isEmpty()) return new ValidationResult(EMPTY_DTO, Map.of());

        Map<UUID, WarehouseStock> stockMap = loadStocks(products.keySet());
        double totalWeight = 0;
        double totalVolume = 0;
        boolean anyFragile = false;

        for (var entry : products.entrySet()) {
            UUID productId = entry.getKey();
            Long requiredQty = entry.getValue();
            if (requiredQty <= 0)
                throw new IllegalArgumentException("Quantity must be positive for product " + productId);

            WarehouseStock stock = stockMap.get(productId);
            if (stock == null) throw lowQuantity("Product not found in warehouse: " + productId);
            if (stock.getQuantity() < requiredQty)
                throw lowQuantity("Not enough quantity for product " + productId
                        + ": required " + requiredQty + ", available " + stock.getQuantity());

            totalWeight += stock.getWeight() * requiredQty;
            totalVolume += stock.getVolume() * requiredQty;
            anyFragile |= stock.isFragile();
        }

        return new ValidationResult(new BookedProductsDto(totalWeight, totalVolume, anyFragile), stockMap);
    }

    private Map<UUID, WarehouseStock> loadStocks(Collection<UUID> productIds) {
        return warehouseStockRepository.findByProductIdIn(new ArrayList<>(productIds)).stream()
                .collect(Collectors.toMap(WarehouseStock::getProductId, Function.identity()));
    }

    private ProductInShoppingCartLowQuantityInWarehouse lowQuantity(String message) {
        return new ProductInShoppingCartLowQuantityInWarehouse(message, message, 400, null);
    }

    private record ValidationResult(BookedProductsDto dto, Map<UUID, WarehouseStock> stockMap) {
    }
}
