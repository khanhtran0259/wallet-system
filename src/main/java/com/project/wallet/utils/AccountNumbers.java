package com.project.wallet.utils;

import java.security.SecureRandom;

/** Generate a 12-digit public account number that is random and difficult to guess. */
public final class AccountNumbers {

    private static final SecureRandom RANDOM = new SecureRandom();

    private AccountNumbers() {
    }

    public static String next() {
        return String.format("%012d", RANDOM.nextLong(1_000_000_000_000L));
    }
}
