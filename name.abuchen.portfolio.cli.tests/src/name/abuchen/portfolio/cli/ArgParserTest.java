package name.abuchen.portfolio.cli;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertThrows;

import java.util.List;

import org.junit.Test;

@SuppressWarnings("nls")
public class ArgParserTest
{
    @Test
    public void testParsesLongShortInlineFlagsAndPositionals()
    {
        var parsed = new ArgParser()
                        .option("name", "n")
                        .option("output", "o")
                        .flag("force", "f")
                        .repeatableOption("tag", "t")
                        .parse(List.of("file.xml", "--name=Checking", "-o", "out.portfolio", "-f", "-t", "a",
                                        "--tag=b"));

        assertThat(parsed.requirePositional(0, "file"), is("file.xml"));
        assertThat(parsed.get("name"), is("Checking"));
        assertThat(parsed.get("output"), is("out.portfolio"));
        assertThat(parsed.has("force"), is(true));
        assertThat(parsed.getAll("tag"), is(List.of("a", "b")));
        assertThat(parsed.get("missing"), is(nullValue()));
    }

    @Test
    public void testDoubleDashTreatsRemainingTokensAsPositionals()
    {
        var parsed = new ArgParser().flag("force").parse(List.of("--force", "--", "--not-a-flag", "-x"));

        assertThat(parsed.has("force"), is(true));
        assertThat(parsed.positionals(), is(List.of("--not-a-flag", "-x")));
    }

    @Test
    public void testRejectsUnknownOptionDuplicateOptionAndMissingValue()
    {
        var parser = new ArgParser().option("name").flag("force");

        assertThrows(CliException.class, () -> parser.parse(List.of("--unknown")));
        assertThrows(CliException.class, () -> parser.parse(List.of("--name", "a", "--name", "b")));
        assertThrows(CliException.class, () -> parser.parse(List.of("--name")));
        assertThrows(CliException.class, () -> parser.parse(List.of("--force=true")));
    }

    @Test
    public void testNegativeNumberIsNotTreatedAsUnknownShortFlag()
    {
        var parsed = new ArgParser().parse(List.of("-123.45"));
        assertThat(parsed.positionals(), is(List.of("-123.45")));
    }
}
