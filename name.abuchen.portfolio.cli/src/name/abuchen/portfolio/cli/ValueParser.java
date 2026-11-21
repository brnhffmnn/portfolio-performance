package name.abuchen.portfolio.cli;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Values;

/**
 * Strict, locale-independent parsers and formatters for CLI values: ISO-8601
 * dates/datetimes, currency codes, monetary amounts, shares, quotes, and
 * exchange rates.
 */
@SuppressWarnings("nls")
public final class ValueParser
{
    private static final DateTimeFormatter SPACE_DATE_TIME_SECONDS = DateTimeFormatter
                    .ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SPACE_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private ValueParser()
    {
    }

    public static LocalDate parseDate(String field, String value)
    {
        if (value == null || value.isBlank())
            throw CliException.validation(field + " must not be blank (expected YYYY-MM-DD)");
        try
        {
            return LocalDate.parse(value.trim());
        }
        catch (DateTimeParseException e)
        {
            throw CliException.validation("Invalid " + field + " '" + value + "': expected ISO date YYYY-MM-DD");
        }
    }

    public static LocalDateTime parseDateTime(String field, String value)
    {
        if (value == null || value.isBlank())
            throw CliException.validation(field + " must not be blank (expected YYYY-MM-DD or YYYY-MM-DDTHH:mm[:ss])");

        String trimmed = value.trim();
        try
        {
            if (trimmed.length() == 10)
                return LocalDate.parse(trimmed).atStartOfDay();
            if (trimmed.contains("T"))
                return LocalDateTime.parse(trimmed);
            if (trimmed.length() == 16)
                return LocalDateTime.parse(trimmed, SPACE_DATE_TIME);
            return LocalDateTime.parse(trimmed, SPACE_DATE_TIME_SECONDS);
        }
        catch (DateTimeParseException e)
        {
            throw CliException.validation("Invalid " + field + " '" + value
                            + "': expected YYYY-MM-DD or YYYY-MM-DDTHH:mm[:ss]");
        }
    }

    public static String parseCurrency(String field, String value)
    {
        if (value == null || value.isBlank())
            throw CliException.validation(field + " must not be blank");

        String code = value.trim().toUpperCase(Locale.ROOT);
        if (CurrencyUnit.getInstance(code) == null)
            throw CliException.validation("Unknown currency '" + value + "' for " + field);
        return code;
    }

    public static long parseAmount(String field, String value, boolean allowZero)
    {
        return parseScaled(field, value, Values.Amount.precision(), allowZero);
    }

    public static long parseShares(String field, String value, boolean allowZero)
    {
        return parseScaled(field, value, Values.Share.precision(), allowZero);
    }

    public static long parseQuote(String field, String value, boolean allowZero)
    {
        return parseScaled(field, value, Values.Quote.precision(), allowZero);
    }

    public static BigDecimal parsePositiveDecimal(String field, String value)
    {
        BigDecimal bd = parseDecimal(field, value);
        if (bd.signum() <= 0)
            throw CliException.validation(field + " must be greater than zero");
        return bd;
    }

    public static boolean parseBoolean(String field, String value)
    {
        if ("true".equalsIgnoreCase(value) || "yes".equalsIgnoreCase(value) || "1".equals(value))
            return true;
        if ("false".equalsIgnoreCase(value) || "no".equalsIgnoreCase(value) || "0".equals(value))
            return false;
        throw CliException.validation("Invalid boolean '" + value + "' for " + field + " (expected true or false)");
    }

    public static int parsePositiveInt(String field, String value)
    {
        try
        {
            int parsed = Integer.parseInt(value.trim());
            if (parsed <= 0)
                throw CliException.validation(field + " must be a positive integer");
            return parsed;
        }
        catch (NumberFormatException e)
        {
            throw CliException.validation("Invalid integer '" + value + "' for " + field);
        }
    }

    public static BigDecimal toDecimal(long scaled, int precision)
    {
        return BigDecimal.valueOf(scaled, precision);
    }

    public static String formatAmount(long scaled)
    {
        return BigDecimal.valueOf(scaled, Values.Amount.precision()).toPlainString();
    }

    public static String formatShares(long scaled)
    {
        BigDecimal bd = BigDecimal.valueOf(scaled, Values.Share.precision()).stripTrailingZeros();
        if (bd.scale() < 0)
            bd = bd.setScale(0, RoundingMode.UNNECESSARY);
        return bd.toPlainString();
    }

    public static String formatQuote(long scaled)
    {
        BigDecimal bd = BigDecimal.valueOf(scaled, Values.Quote.precision()).stripTrailingZeros();
        if (bd.scale() < 2)
            bd = bd.setScale(2, RoundingMode.UNNECESSARY);
        return bd.toPlainString();
    }

    private static long parseScaled(String field, String value, int precision, boolean allowZero)
    {
        BigDecimal bd = parseDecimal(field, value);
        if (allowZero ? bd.signum() < 0 : bd.signum() <= 0)
        {
            throw CliException.validation(field + (allowZero ? " must not be negative" : " must be greater than zero"));
        }

        BigDecimal stripped = bd.stripTrailingZeros();
        if (stripped.scale() > precision)
        {
            throw CliException.validation(field + " '" + value + "' exceeds maximum precision of " + precision
                            + " decimal places");
        }

        try
        {
            return bd.movePointRight(precision).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
        }
        catch (ArithmeticException e)
        {
            throw CliException.validation(field + " '" + value + "' is out of range");
        }
    }

    private static BigDecimal parseDecimal(String field, String value)
    {
        if (value == null || value.isBlank())
            throw CliException.validation(field + " must not be blank");
        try
        {
            return new BigDecimal(value.trim());
        }
        catch (NumberFormatException e)
        {
            throw CliException.validation("Invalid number '" + value + "' for " + field);
        }
    }
}
