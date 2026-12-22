package com.smartbusiness.platform.common.money;

import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.regex.Pattern;

@JsonDeserialize(using = MoneyCents.MoneyCentsDeserializer.class)
public final class MoneyCents {

    private static final Pattern DECIMAL_PATTERN = Pattern.compile("(?:0|[1-9]\\d*)(?:\\.\\d+)?");
    private static final Pattern INTEGER_PATTERN = Pattern.compile("(?:0|[1-9]\\d*)");

    private final long value;

    private MoneyCents(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("Money cents must not be negative");
        }
        this.value = value;
    }

    public static MoneyCents of(long value) {
        return new MoneyCents(value);
    }

    public static MoneyCents parse(String amount, MoneyUnit unit) {
        if (amount == null || !DECIMAL_PATTERN.matcher(amount).matches()) {
            throw new IllegalArgumentException("Amount must be a nonnegative canonical decimal string");
        }
        if (unit == null) {
            throw new IllegalArgumentException("Money unit is required");
        }

        BigDecimal decimalAmount = new BigDecimal(amount);
        int maximumScale = unit.maximumFractionDigits();
        if (decimalAmount.scale() > maximumScale) {
            // 表格软件存数值时可能带浮点尾差（如 8888.88 存成 8888.879999999999），
            // 能无损失舍入到货币单位精度就接受，真实的多余小数仍然拒绝。
            BigDecimal rounded = decimalAmount.setScale(maximumScale, RoundingMode.HALF_UP);
            if (decimalAmount.subtract(rounded).abs().compareTo(new BigDecimal("0.000001")) > 0) {
                throw new IllegalArgumentException("Amount has more fractional digits than the money unit permits");
            }
            decimalAmount = rounded;
        }

        try {
            BigDecimal cents = decimalAmount.multiply(unit.centsPerUnitAsBigDecimal());
            return new MoneyCents(cents.setScale(0, RoundingMode.UNNECESSARY).longValueExact());
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Amount is outside the signed long cent range", exception);
        }
    }

    public long value() {
        return value;
    }

    @JsonValue
    public String jsonValue() {
        return Long.toString(value);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof MoneyCents moneyCents && value == moneyCents.value;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    @Override
    public String toString() {
        return jsonValue();
    }

    private static MoneyCents fromJsonValue(String cents) {
        if (cents == null || !INTEGER_PATTERN.matcher(cents).matches()) {
            throw new IllegalArgumentException("Money cents JSON value must be a canonical decimal integer string");
        }

        try {
            return new MoneyCents(Long.parseLong(cents));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Money cents JSON value is outside the signed long range", exception);
        }
    }

    public static final class MoneyCentsDeserializer extends JsonDeserializer<MoneyCents> {

        @Override
        public MoneyCents deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return (MoneyCents) context.handleUnexpectedToken(MoneyCents.class, parser);
            }

            String cents = parser.getText();
            try {
                return fromJsonValue(cents);
            } catch (IllegalArgumentException exception) {
                throw context.weirdStringException(cents, MoneyCents.class, exception.getMessage());
            }
        }
    }
}
