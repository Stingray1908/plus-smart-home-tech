package ru.yandex.practicum.mapper;

import org.springframework.stereotype.Component;
import ru.yandex.practicum.dto.DimensionDto;
import ru.yandex.practicum.dto.NewProductInWarehouseRequest;
import ru.yandex.practicum.entity.WarehouseStock;

@Component
public class WarehouseStockMapper {

    public WarehouseStock toEntity(NewProductInWarehouseRequest request) {
        DimensionDto d = request.getDimension();
        return WarehouseStock.builder()
                .productId(request.getProductId())
                .fragile(request.isFragile())
                .weight(request.getWeight())
                .volume(d == null ? 0 : d.getWidth() * d.getHeight() * d.getDepth())
                .quantity(0L)
                .build();
    }
}
