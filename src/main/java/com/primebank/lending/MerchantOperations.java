package com.primebank.lending;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.util.concurrent.ThreadLocalRandom;

/** Request building and sending shared by the Retail and SME menu operations. */
abstract class MerchantOperations {

    private static final String ID_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    final Config.Merchant merchant;
    final ApiClient api;
    final Prompt prompt;

    MerchantOperations(Config.Merchant merchant, ApiClient api, Prompt prompt) {
        this.merchant = merchant;
        this.api = api;
        this.prompt = prompt;
    }

    void header(String title) {
        System.out.println();
        System.out.println("--- " + title + " (" + merchant.name + ") ---");
        System.out.println("(Press Enter to keep the default value)");
    }

    /**
     * Common envelope fields shared by every request, in the order the API expects. The service code
     * comes from the first of {@code serviceCodeFields} that is set in the merchant's defaults.
     */
    ObjectNode baseRequest(String... serviceCodeFields) {
        String serviceCode = null;
        for (String field : serviceCodeFields) {
            serviceCode = firstNonNull(serviceCode, merchant.def(field));
        }
        ObjectNode body = Config.JSON.createObjectNode();
        body.put("requesterId", merchant.def("requesterId"));
        body.put("requestId", requestId(firstNonNull(merchant.def("requestIdPrefix"), "mrcn"), 10));
        body.put("clientToken", merchant.def("clientToken"));
        body.put("serviceCode", serviceCode);
        body.put("clientChannel", merchant.def("clientChannel"));
        return body;
    }

    HttpResponse<String> send(String path, ObjectNode body) {
        HttpResponse<String> resp = api.post(path, body);
        if (resp != null) {
            ApiClient.printResponse(resp);
        }
        return resp;
    }

    String merchantCode() {
        return firstNonNull(merchant.def("merchantCode"), merchant.key);
    }

    /** Account number from a binding response (top level or under "data"), if it has one. */
    static String accountNumberOf(JsonNode bindingResponse) {
        String[] keys = {"accountNumber", "accountNo", "account_number"};
        return firstNonNull(
                ApiClient.firstText(bindingResponse, keys),
                ApiClient.firstText(dataOf(bindingResponse), keys));
    }

    static JsonNode dataOf(JsonNode node) {
        return node == null ? null : node.get("data");
    }

    static JsonNode objectOrNull(String body) {
        JsonNode json = ApiClient.parse(body);
        return json != null && json.isObject() ? json : null;
    }

    static void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    @SafeVarargs
    static <T> T firstNonNull(T... values) {
        for (T value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /** Request ID of exactly {@code length} characters: prefix + random A-Z/0-9. */
    static String requestId(String prefix, int length) {
        String clean = prefix.length() > length ? prefix.substring(0, length) : prefix;
        StringBuilder id = new StringBuilder(clean);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        while (id.length() < length) {
            id.append(ID_ALPHABET.charAt(random.nextInt(ID_ALPHABET.length())));
        }
        return id.toString();
    }

    /** Parses an amount like "40,000" or "5201.99"; falls back to the default on bad input. */
    static BigDecimal parseAmount(String raw, BigDecimal fallback) {
        try {
            return normalize(new BigDecimal(raw.replace(",", "").trim()));
        } catch (NumberFormatException e) {
            System.out.println("[-] Invalid amount '" + raw + "', using default " + plain(fallback) + ".");
            return fallback;
        }
    }

    static BigDecimal normalize(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    static String plain(BigDecimal value) {
        return normalize(value).toPlainString();
    }
}
