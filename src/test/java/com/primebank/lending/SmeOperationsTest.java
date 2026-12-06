package com.primebank.lending;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmeOperationsTest {

    @Test
    void splitAmountMultipliesBackToTheAmount() {
        for (String raw : new String[] {"10000", "40000", "5201.99", "7", "0.5", "123456.78", "1"}) {
            BigDecimal amount = new BigDecimal(raw);
            for (int i = 0; i < 50; i++) {
                BigDecimal[] item = SmeOperations.splitAmount(amount);
                assertEquals(0, item[0].multiply(item[1]).compareTo(amount), raw);
                assertTrue(item[0].scale() <= 0, "whole quantity for " + raw);
                assertTrue(item[1].scale() <= 2, "unit price has at most 2 decimals for " + raw);
            }
        }
    }
}
