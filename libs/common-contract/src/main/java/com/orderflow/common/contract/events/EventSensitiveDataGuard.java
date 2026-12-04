package com.orderflow.common.contract.events;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prevents secrets, JWT bearer tokens, passwords, raw card PANs, or CVVs from entering
 * persisted outbox rows or published RabbitMQ messages.
 */
public final class EventSensitiveDataGuard {

    private static final Pattern UUID_PATTERN = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern ISO_INSTANT_PATTERN = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?Z?");
    private static final Pattern PAN_LIKE_DIGITS = Pattern.compile("\\b(?:\\d[ -]?){13,19}\\b");
    private static final Pattern BEARER_JWT = Pattern.compile("(?i)bearer\\s+[a-z0-9\\-_]+\\.[a-z0-9\\-_]+\\.[a-z0-9\\-_]+");
    private static final Pattern SECRET_FIELD_HINT = Pattern.compile("(?i)\"(?:password|clientsecret|secretkey|privatekey|cvv|cvc|cardnumber|pan)\"\\s*:");

    private EventSensitiveDataGuard() {
    }

    public static void assertSafePayload(String serializedPayload) {
        if (serializedPayload == null || serializedPayload.isBlank()) {
            return;
        }
        if (BEARER_JWT.matcher(serializedPayload).find()
                || SECRET_FIELD_HINT.matcher(serializedPayload).find()
                || serializedPayload.toLowerCase(Locale.ROOT).contains("begin rsa private key")
                || serializedPayload.toLowerCase(Locale.ROOT).contains("begin private key")) {
            throw new IllegalArgumentException("Refusing to serialize sensitive credential or key material into domain event");
        }
        String sanitizedForPan = ISO_INSTANT_PATTERN.matcher(
                UUID_PATTERN.matcher(serializedPayload).replaceAll(" ")
        ).replaceAll(" ");
        Matcher panMatcher = PAN_LIKE_DIGITS.matcher(sanitizedForPan);
        while (panMatcher.find()) {
            String digits = panMatcher.group().replaceAll("\\D", "");
            if (digits.length() >= 13 && digits.length() <= 19
                    && !digits.startsWith("202")
                    && isLuhnValid(digits)) {
                throw new IllegalArgumentException("Refusing to serialize card PAN-like digit sequence into domain event");
            }
        }
    }

    private static boolean isLuhnValid(String digits) {
        int sum = 0;
        boolean alternate = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int n = digits.charAt(i) - '0';
            if (alternate) {
                n *= 2;
                if (n > 9) {
                    n -= 9;
                }
            }
            sum += n;
            alternate = !alternate;
        }
        return sum % 10 == 0;
    }
}
