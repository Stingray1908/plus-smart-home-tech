package ru.yandex.practicum.mapper;

import org.springframework.stereotype.Component;
import ru.yandex.practicum.dto.AddressDto;
import ru.yandex.practicum.dto.DeliveryDto;
import ru.yandex.practicum.entity.Delivery;

@Component
public class DeliveryMapper {

    public Delivery toEntity(DeliveryDto dto) {
        Delivery entity = new Delivery();
        updateEntity(entity, dto);
        return entity;
    }

    public void updateEntity(Delivery entity, DeliveryDto dto) {
        fillAddress(entity, dto.getFromAddress(), true);
        fillAddress(entity, dto.getToAddress(), false);
        entity.setOrderId(dto.getOrderId());
        if (dto.getDeliveryState() != null) {
            entity.setDeliveryState(dto.getDeliveryState());
        }
    }

    public DeliveryDto toDto(Delivery e) {
        return DeliveryDto.builder()
                .deliveryId(e.getId())
                .fromAddress(toAddressDto(e.getFromCountry(), e.getFromCity(),
                        e.getFromStreet(), e.getFromHouse(), e.getFromFlat()))
                .toAddress(toAddressDto(e.getToCountry(), e.getToCity(),
                        e.getToStreet(), e.getToHouse(), e.getToFlat()))
                .orderId(e.getOrderId())
                .deliveryState(e.getDeliveryState())
                .build();
    }

    private AddressDto toAddressDto(String country, String city,
                                    String street, String house, String flat) {
        return AddressDto.builder()
                .country(country)
                .city(city)
                .street(street)
                .house(house)
                .flat(flat)
                .build();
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
}
