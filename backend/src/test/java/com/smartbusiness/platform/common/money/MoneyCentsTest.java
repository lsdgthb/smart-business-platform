package com.smartbusiness.platform.common.money;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MoneyCentsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void parsesOneMicroWanAsOneCent() {
        assertEquals(1L, MoneyCents.parse("0.000001", MoneyUnit.WAN).value());
    }

    @Test
    void parsesExactYuanAndWanAmountsWithoutRounding() {
        assertEquals(123L, MoneyCents.parse("1.23", MoneyUnit.YUAN).value());
        assertEquals(1_230_000L, MoneyCents.parse("1.23", MoneyUnit.WAN).value());
        assertEquals(0L, MoneyCents.parse("0", MoneyUnit.YUAN).value());
    }

    @Test
    void rejectsAmountsThatCannotBeRepresentedAsWholeCents() {
        assertThrows(IllegalArgumentException.class,
                () -> MoneyCents.parse("0.001", MoneyUnit.YUAN));
        assertThrows(IllegalArgumentException.class,
                () -> MoneyCents.parse("0.0000001", MoneyUnit.WAN));
        assertThrows(IllegalArgumentException.class,
                () -> MoneyCents.parse("1.000", MoneyUnit.YUAN));
    }

    @Test
    void rejectsNonCanonicalDecimalInput() {
        String[] invalidValues = {
                "", " ", " 1", "1 ", "+1", "-1", "1,000", "1e2", "NaN", "Infinity", "01", "00.1", ".1", "1."
        };

        for (String invalidValue : invalidValues) {
            assertThrows(IllegalArgumentException.class,
                    () -> MoneyCents.parse(invalidValue, MoneyUnit.YUAN), invalidValue);
        }
        assertThrows(IllegalArgumentException.class, () -> MoneyCents.parse(null, MoneyUnit.YUAN));
    }

    @Test
    void rejectsValuesOutsideSignedLongRangeAndNegativeFactoryValues() {
        assertEquals(Long.MAX_VALUE,
                MoneyCents.parse("92233720368547758.07", MoneyUnit.YUAN).value());
        assertThrows(IllegalArgumentException.class,
                () -> MoneyCents.parse("92233720368547758.08", MoneyUnit.YUAN));
        assertThrows(IllegalArgumentException.class, () -> MoneyCents.of(-1));
    }

    @Test
    void serializesAsDecimalIntegerStringAndOnlyDeserializesThatString() throws Exception {
        assertEquals("\"123\"", objectMapper.writeValueAsString(MoneyCents.of(123)));
        assertEquals(123L, objectMapper.readValue("\"123\"", MoneyCents.class).value());

        assertThrows(Exception.class, () -> objectMapper.readValue("123", MoneyCents.class));
        assertThrows(Exception.class, () -> objectMapper.readValue("123.0", MoneyCents.class));
        assertThrows(Exception.class, () -> objectMapper.readValue("1e2", MoneyCents.class));
        assertThrows(Exception.class, () -> objectMapper.readValue("\"001\"", MoneyCents.class));
        assertThrows(Exception.class, () -> objectMapper.readValue("\"-1\"", MoneyCents.class));
    }
}
