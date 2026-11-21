package name.abuchen.portfolio.cli;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.junit.Test;

@SuppressWarnings("nls")
public class ValueParserTest
{
    @Test
    public void testParseDateAndDateTime()
    {
        assertThat(ValueParser.parseDate("date", "2025-03-15"), is(LocalDate.of(2025, 3, 15)));
        assertThat(ValueParser.parseDateTime("date", "2025-03-15"), is(LocalDateTime.of(2025, 3, 15, 0, 0)));
        assertThat(ValueParser.parseDateTime("date", "2025-03-15T14:30"), is(LocalDateTime.of(2025, 3, 15, 14, 30)));
        assertThat(ValueParser.parseDateTime("date", "2025-03-15T14:30:45"),
                        is(LocalDateTime.of(2025, 3, 15, 14, 30, 45)));
        assertThat(ValueParser.parseDateTime("date", "2025-03-15 09:15"), is(LocalDateTime.of(2025, 3, 15, 9, 15)));
        assertThat(ValueParser.parseDateTime("date", "2025-03-15 09:15:22"),
                        is(LocalDateTime.of(2025, 3, 15, 9, 15, 22)));

        assertThrows(CliException.class, () -> ValueParser.parseDate("date", "15.03.2025"));
        assertThrows(CliException.class, () -> ValueParser.parseDateTime("date", "not-a-date"));
    }

    @Test
    public void testParseCurrencyAndScaledValues()
    {
        assertThat(ValueParser.parseCurrency("currency", "eur"), is("EUR"));
        assertThat(ValueParser.parseCurrency("currency", "USD"), is("USD"));
        assertThrows(CliException.class, () -> ValueParser.parseCurrency("currency", "INVALID"));

        assertThat(ValueParser.parseAmount("amount", "1234.56", false), is(123456L));
        assertThat(ValueParser.parseAmount("amount", "0", true), is(0L));
        assertThrows(CliException.class, () -> ValueParser.parseAmount("amount", "0", false));
        assertThrows(CliException.class, () -> ValueParser.parseAmount("amount", "-10.00", true));
        assertThrows(CliException.class, () -> ValueParser.parseAmount("amount", "1.234", false));

        assertThat(ValueParser.parseShares("shares", "12.34567890", false), is(1234567890L));
        assertThat(ValueParser.formatShares(1234567890L), is("12.3456789"));
        assertThat(ValueParser.formatShares(500000000L), is("5"));

        assertThat(ValueParser.parseQuote("quote", "150.25", false), is(15025000000L));
        assertThat(ValueParser.formatQuote(15025000000L), is("150.25"));
        assertThat(ValueParser.formatQuote(15000000000L), is("150.00"));
    }
}
