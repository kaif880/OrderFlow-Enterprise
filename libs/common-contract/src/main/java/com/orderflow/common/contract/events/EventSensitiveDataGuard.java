package com.orderflow.common.contract.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Schema-aware sensitive data guard preventing JWT bearer tokens, secrets, passwords,
 * private keys, CVVs, or Luhn-valid card PANs from entering outbox events or RabbitMQ messages.
 */
public final class EventSensitiveDataGuard {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final Pattern UUID_PATTERN = Pattern.compile("(?<![0-9a-fA-F])[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?![0-9a-fA-F])");
    private static final Pattern ISO_INSTANT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?Z");
    private static final Pattern JACKSON_EPOCH_SECONDS = Pattern.compile("-?\\d{1,12}(?:\\.\\d{1,9})?");
    private static final Pattern INVENTORY_EXPIRATION_PATH = Pattern.compile("/payload/items/\\d+/expiresAt");
    private static final Pattern ORDER_NUMBER = Pattern.compile("ORD-(\\d{8})-[A-F0-9]{8}");
    private static final Pattern PAYMENT_NUMBER = Pattern.compile("PAY-(\\d{8})-[A-F0-9]{8}");
    private static final Pattern PAN_LIKE_DIGITS = Pattern.compile("\\b(?:\\d[ -]?){13,19}\\b");
    private static final Pattern BEARER_JWT = Pattern.compile("(?i)(?:bearer\\s+[a-z0-9_-]+|eyJ[a-z0-9_-]{5,})\\.[a-z0-9_-]+\\.[a-z0-9_-]+");
    private static final Pattern SECRET_FIELD_HINT = Pattern.compile("(?i)\"(?:password|current[-_]?password|new[-_]?password|client[-_]?secret|secret[-_]?key|private[-_]?key|access[-_]?token|refresh[-_]?token|authorization|cookie|cvv|cvc|card[-_]?number|pan)\"\\s*:");

    private static final Set<String> FORBIDDEN_FIELD_NAMES = Set.of(
            "password", "currentpassword", "newpassword", "clientsecret", "secretkey", "privatekey",
            "accesstoken", "refreshtoken", "authorization", "cookie", "cvv", "cvc", "cardnumber", "pan"
    );

    private static final Set<String> INVENTORY_REPLY_EVENTS = Set.of(
            EventTypes.INVENTORY_RESERVATION_COMPLETED, EventTypes.INVENTORY_RESERVATION_REJECTED,
            EventTypes.INVENTORY_CONFIRMATION_COMPLETED, EventTypes.INVENTORY_CONFIRMATION_FAILED,
            EventTypes.INVENTORY_RESERVATION_RELEASED, EventTypes.INVENTORY_CONFIRMATION_REVERSED
    );

    private EventSensitiveDataGuard() {
    }

    public static void assertSafePayload(String serializedPayload) {
        if (serializedPayload == null || serializedPayload.isBlank()) {
            return;
        }
        scanCredentials(serializedPayload);

        try {
            JsonNode root = MAPPER.readTree(serializedPayload);
            if (root != null) {
                boolean envelopeV1 = root.path("schemaVersion").isIntegralNumber()
                        && root.path("schemaVersion").intValue() == EventTypes.SCHEMA_VERSION_V1
                        && root.path("eventType").isTextual() && root.path("payload").isObject();
                String orderNumber = root.path("payload").path("orderNumber").asText();
                Pattern orderReference = envelopeV1 && isStampedReference(ORDER_NUMBER, orderNumber)
                        ? Pattern.compile("(?<![A-Za-z0-9])" + Pattern.quote(orderNumber) + "(?![A-Za-z0-9])") : null;
                inspectNode("", root, envelopeV1,
                        envelopeV1 && root.path("payload").path("items").isArray()
                                && INVENTORY_REPLY_EVENTS.contains(root.path("eventType").asText()), orderReference);
                return;
            }
        } catch (JsonProcessingException ex) {
            // Scan non-JSON text without applying schema exclusions.
        }

        scanTextForPan(UUID_PATTERN.matcher(serializedPayload).replaceAll(" "));
    }

    private static void inspectNode(String path, JsonNode node, boolean envelopeV1, boolean inventoryReply, Pattern orderReference) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String fieldName = entry.getKey();
                String normalized = fieldName.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
                if (FORBIDDEN_FIELD_NAMES.contains(normalized)) {
                    throw new IllegalArgumentException("Refusing to serialize sensitive credential or card secret field into domain event");
                }
                scanCredentials(fieldName);
                scanTextForPan(fieldName);
                inspectNode(path + "/" + fieldName.replace("~", "~0").replace("/", "~1"),
                        entry.getValue(), envelopeV1, inventoryReply, orderReference);
            }
            return;
        }
        if (node.isArray()) {
            for (int index = 0; index < node.size(); index++) {
                inspectNode(path + "/" + index, node.get(index), envelopeV1, inventoryReply, orderReference);
            }
            return;
        }
        if (node.isTextual() || node.isNumber()) {
            String value = node.isFloatingPointNumber() ? node.decimalValue().toPlainString() : node.asText();
            scanCredentials(value);
            boolean timestamp = envelopeV1 && path.equals("/timestamp")
                    || inventoryReply && INVENTORY_EXPIRATION_PATH.matcher(path).matches();
            if (timestamp && isTimestamp(node, value)) {
                return;
            }
            Pattern reference = switch (path) {
                case "/payload/orderNumber" -> ORDER_NUMBER;
                case "/payload/paymentNumber" -> PAYMENT_NUMBER;
                default -> null;
            };
            if (envelopeV1 && reference != null && isStampedReference(reference, value)) {
                return;
            }
            if (orderReference != null && (path.equals("/payload/reason") || path.equals("/payload/message")
                    || path.equals("/payload/subject"))) {
                value = orderReference.matcher(value).replaceAll(" ");
            }
            scanTextForPan(UUID_PATTERN.matcher(value).replaceAll(" "));
        }
    }

    private static boolean isTimestamp(JsonNode node, String value) {
        if (node.isNumber()) {
            return JACKSON_EPOCH_SECONDS.matcher(value).matches();
        }
        if (!ISO_INSTANT.matcher(value).matches()) {
            return false;
        }
        try {
            OffsetDateTime.parse(value);
            return true;
        } catch (DateTimeParseException ex) {
            return false;
        }
    }

    private static boolean isStampedReference(Pattern pattern, String value) {
        Matcher reference = pattern.matcher(value);
        if (!reference.matches()) {
            return false;
        }
        try {
            LocalDate.parse(reference.group(1), DateTimeFormatter.BASIC_ISO_DATE);
            return true;
        } catch (DateTimeParseException ex) {
            return false;
        }
    }

    private static void scanCredentials(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("begin ") && lower.contains("private key")) {
            throw new IllegalArgumentException("Refusing to serialize private key material into domain event");
        }
        if (BEARER_JWT.matcher(text).find() || SECRET_FIELD_HINT.matcher(text).find()) {
            throw new IllegalArgumentException("Refusing to serialize sensitive credential or card secret field into domain event");
        }
    }

    private static void scanTextForPan(String candidateText) {
        Matcher panMatcher = PAN_LIKE_DIGITS.matcher(candidateText);
        while (panMatcher.find()) {
            String digits = panMatcher.group().replaceAll("\\D", "");
            if (digits.length() >= 13 && digits.length() <= 19 && isLuhnValid(digits)) {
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
