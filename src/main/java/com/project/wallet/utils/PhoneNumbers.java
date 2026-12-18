package com.project.wallet.utils;

import com.project.wallet.exception.ApiException;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Normalize phone numbers to the international E.164 format (e.g., +84901234567).
 * Default the country code to Vietnam (+84): "0901234567" becomes "+84901234567".
 */

public final class PhoneNumbers {

    private static final Pattern E164 = Pattern.compile("^\\+[1-9][0-9]{7,14}$");
    private static final Pattern SEPARATORS = Pattern.compile("[\\s.\\-()]");

    private PhoneNumbers() {
    }

    public static Optional<String> tryNormalize(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String s = SEPARATORS.matcher(raw.trim()).replaceAll("");
        String e164;
        if (s.startsWith("+")) {
            e164 = s;
        } else if (s.startsWith("00")) {
            e164 = "+" + s.substring(2);
        } else if (s.startsWith("0")) {
            e164 = "+84" + s.substring(1);
        } else if (s.startsWith("84")) {
            e164 = "+" + s;
        } else {
            return Optional.empty();
        }
        return E164.matcher(e164).matches() ? Optional.of(e164) : Optional.empty();
    }

    public static String normalize(String raw) {
        return tryNormalize(raw)
            .orElseThrow(() -> ApiException.badRequest("INVALID_PHONE", "Invalid phone number"));
    }
}
