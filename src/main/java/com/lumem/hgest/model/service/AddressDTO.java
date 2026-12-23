package com.lumem.hgest.model.service;

import jakarta.validation.constraints.Size;

public record AddressDTO(
        @Size(max = 255) String street,
        @Size(max = 20) String number,
        @Size(max = 120) String complement,
        @Size(max = 120) String neighborhood,
        @Size(max = 120) String city
) {

    public static AddressDTO of(Address address) {
        if (address == null) return null;
        return new AddressDTO(address.getStreet(), address.getNumber(), address.getComplement(),
                address.getNeighborhood(), address.getCity());
    }

    public Address toAddress() {
        String street = clean(this.street);
        String number = clean(this.number);
        String complement = clean(this.complement);
        String neighborhood = clean(this.neighborhood);
        String city = clean(this.city);
        if (street == null && number == null && complement == null && neighborhood == null && city == null)
            return null;
        return new Address(street, number, complement, neighborhood, city);
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
