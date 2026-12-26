package com.lumem.hgest.model.client;

import java.util.Locale;

public final class ClientDocument {

    private static final int[] CPF_WEIGHTS = {11, 10, 9, 8, 7, 6, 5, 4, 3, 2};
    private static final int[] CNPJ_WEIGHTS = {6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2};

    private ClientDocument() { }

    public static String normalize(String document) {
        if (document == null) return null;
        String clean = document.replaceAll("[\\s./-]", "").toUpperCase(Locale.ROOT);
        return clean.isEmpty() ? null : clean;
    }

    public static boolean isValid(String document) {
        if (document.chars().distinct().count() == 1) return false;
        if (document.matches("[0-9]{11}")) return hasCheckDigits(document, 9, CPF_WEIGHTS);
        if (document.matches("[0-9A-Z]{12}[0-9]{2}")) return hasCheckDigits(document, 12, CNPJ_WEIGHTS);
        return false;
    }

    private static boolean hasCheckDigits(String document, int base, int[] weights) {
        return document.charAt(base) - '0' == checkDigit(document, base, weights)
                && document.charAt(base + 1) - '0' == checkDigit(document, base + 1, weights);
    }

    private static int checkDigit(String document, int length, int[] weights) {
        int sum = 0;
        for (int i = 0; i < length; i++)
            sum += (document.charAt(i) - '0') * weights[weights.length - length + i];
        int rest = sum % 11;
        return rest < 2 ? 0 : 11 - rest;
    }
}
