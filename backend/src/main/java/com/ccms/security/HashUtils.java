package com.ccms.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

public final class HashUtils {
    private static final SecureRandom RANDOM = new SecureRandom();

    private HashUtils() {}

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static final char[] ENROLLMENT_ALPHABET =
        "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();

    public static String generateOpaqueToken(int byteLength) {
        byte[] bytes = new byte[byteLength];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String generateEnrollmentCode() {
        StringBuilder sb = new StringBuilder(23);
        for (int group = 0; group < 4; group++) {
            if (group > 0) sb.append('-');
            for (int i = 0; i < 5; i++) {
                sb.append(ENROLLMENT_ALPHABET[RANDOM.nextInt(ENROLLMENT_ALPHABET.length)]);
            }
        }
        return sb.toString();
    }
}
