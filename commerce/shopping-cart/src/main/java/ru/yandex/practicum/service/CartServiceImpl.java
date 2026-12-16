package ru.yandex.practicum.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.practicum.api.WarehouseServiceApi;
import ru.yandex.practicum.dto.BookedProductsDto;
import ru.yandex.practicum.dto.ShoppingCartDto;
import ru.yandex.practicum.entity.CartItem;
import ru.yandex.practicum.entity.ShoppingCart;
import ru.yandex.practicum.exception.CartNotActiveException;
import ru.yandex.practicum.exception.CartNotFoundException;
import ru.yandex.practicum.exception.NoProductsInShoppingCartException;
import ru.yandex.practicum.exception.NotAuthorizedUserException;
import ru.yandex.practicum.mapper.ShoppingCartMapper;
import ru.yandex.practicum.repository.CartItemRepository;
import ru.yandex.practicum.repository.ShoppingCartRepository;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class CartServiceImpl implements CartService {

    private final CartItemRepository cartItemRepository;
    private final ShoppingCartRepository shoppingCartRepository;
    private final WarehouseServiceApi warehouseClient;
    private final ShoppingCartMapper cartMapper;

    @Transactional
    public ShoppingCartDto addToCart(String username, Map<UUID, Long> products) {
        validateUsername(username);

        ShoppingCart cart = getOrCreateCart(username);

        requireActiveCart(cart, "Добавление товаров запрещено.");

        checkWithWarehouse(cart, products);

        cartItemRepository.deleteByCartId(cart.getShoppingCartId());

        List<CartItem> items = products.entrySet().stream()
                .map(e -> cartMapper.toEntity(cart, e.getKey(), e.getValue()))
                .toList();

        cartItemRepository.saveAll(items);

        return cartMapper.toDto(cart, items);
    }

    @Transactional
    public void deactivateCart(String username) {
        validateUsername(username);

        ShoppingCart cart = shoppingCartRepository.findByUsername(username)
                .orElseThrow(() -> new CartNotFoundException(
                        "Cart not found",
                        "Корзины для пользователя " + username + " не найдено",
                        404
                ));

        cart.setActive(false);
        shoppingCartRepository.save(cart);
    }

    @Transactional
    public ShoppingCartDto removeProductsFromCart(String username, List<UUID> productIds) {
        validateUsername(username);

        ShoppingCart cart = getOrCreateCart(username);

        if (productIds == null || productIds.isEmpty()) {
            return cartMapper.toDto(cart, cartItemRepository.findByCartId(cart.getShoppingCartId()));
        }

        requireActiveCart(cart, "Удаление товаров запрещено.");

        requireProductsInCart(cart.getShoppingCartId(), productIds);

        cartItemRepository.deleteByCartIdAndProductIds(cart.getShoppingCartId(), productIds);
        return cartMapper.toDto(cart, cartItemRepository.findByCartId(cart.getShoppingCartId()));
    }

    @Transactional
    public ShoppingCartDto changeQuantity(String username, UUID productId, long newQuantity) {
        validateUsername(username);

        if (newQuantity < 0) {
            throw new IllegalArgumentException("Количество не может быть отрицательным");
        }

        ShoppingCart cart = getOrCreateCart(username);

        requireActiveCart(cart, "Изменение количества товаров запрещено.");

        List<CartItem> items = cartItemRepository.findByCartId(cart.getShoppingCartId());

        requireProductsInCart(cart.getShoppingCartId(), List.of(productId));

        List<CartItem> matchingItems = items.stream()
                .filter(i -> i.getProductId().equals(productId))
                .toList();

        long totalQuantity = matchingItems.stream()
                .mapToLong(CartItem::getQuantity)
                .sum();

        if (totalQuantity == newQuantity) {
            return cartMapper.toDto(cart, items);
        }

        matchingItems.forEach(item -> cartItemRepository.deleteById(item.getId()));

        if (newQuantity > 0) {
            cartItemRepository.save(cartMapper.toEntity(cart, productId, newQuantity));
        }

        return cartMapper.toDto(cart, cartItemRepository.findByCartId(cart.getShoppingCartId()));
    }

    @Transactional(readOnly = true)
    public ShoppingCartDto getShoppingCart(String username) {
        validateUsername(username);

        ShoppingCart cart = getOrCreateCart(username);
        return cartMapper.toDto(cart, cartItemRepository.findByCartId(cart.getShoppingCartId()));
    }

    private void validateUsername(String username) {
        if (username == null || username.isBlank()) {
            throw new NotAuthorizedUserException(
                    "Username is blank",
                    "Имя пользователя не должно быть пустым",
                    401
            );
        }
    }

    private void requireActiveCart(ShoppingCart cart, String actionMessage) {
        if (!cart.isActive()) {
            throw new CartNotActiveException(
                    "User cart is deactivated",
                    "Корзина пользователя " + cart.getUsername() + " неактивна. " + actionMessage,
                    403
            );
        }
    }

    private BookedProductsDto checkWithWarehouse(ShoppingCart cart, Map<UUID, Long> products) {
        ShoppingCartDto cartForCheck = ShoppingCartDto.builder()
                .shoppingCartId(cart.getShoppingCartId())
                .products(products)
                .build();

        return warehouseClient.check(cartForCheck).getBody();
    }

    private ShoppingCart getOrCreateCart(String username) {
        Optional<ShoppingCart> opt = shoppingCartRepository.findByUsername(username);
        if (opt.isPresent()) {
            return opt.get();
        }

        ShoppingCart newCart = new ShoppingCart();
        newCart.setShoppingCartId(UUID.randomUUID());
        newCart.setUsername(username);
        newCart.setActive(true);

        return shoppingCartRepository.save(newCart);
    }

    private void requireProductsInCart(UUID cartId, Collection<UUID> productIds) {
        Set<UUID> existingIds = cartItemRepository.findByCartId(cartId).stream()
                .map(CartItem::getProductId)
                .collect(Collectors.toSet());

        List<UUID> missingIds = productIds.stream()
                .filter(id -> !existingIds.contains(id))
                .toList();

        if (missingIds.isEmpty()) {
            return;
        }

        String userMessage = missingIds.size() == 1
                ? "Товар с ID " + missingIds.get(0) + " не найден в корзине"
                : "Некоторые товары не найдены в корзине: " + missingIds;

        throw new NoProductsInShoppingCartException(
                "Some product IDs not found in cart",
                userMessage,
                400
        );
    }

}
