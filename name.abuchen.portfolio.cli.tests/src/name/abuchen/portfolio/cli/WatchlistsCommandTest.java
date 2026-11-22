package name.abuchen.portfolio.cli;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.ClientFactory;
import name.abuchen.portfolio.model.SaveFlag;
import name.abuchen.portfolio.model.Watchlist;

@SuppressWarnings("nls")
public class WatchlistsCommandTest
{
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private record CliRun(int exitCode, String stdout, String stderr)
    {
        JsonObject jsonOut()
        {
            return JsonParser.parseString(stdout).getAsJsonObject();
        }

        JsonObject jsonErr()
        {
            return JsonParser.parseString(stderr).getAsJsonObject();
        }
    }

    private CliRun runCli(String... args)
    {
        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outBuf, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBuf, true, StandardCharsets.UTF_8);
        ByteArrayInputStream in = new ByteArrayInputStream(new byte[0]);

        PortfolioCli cli = new PortfolioCli(out, err, in, Map.<String, String>of()::get, null);
        int code = cli.run(args);
        return new CliRun(code, outBuf.toString(StandardCharsets.UTF_8), errBuf.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void testWatchlistCrudAndSecurityMembershipInXmlAndBinary() throws IOException
    {
        Path dir = temp.newFolder("watchlists").toPath();
        Path xmlFile = dir.resolve("portfolio.xml");
        Path binFile = dir.resolve("portfolio.portfolio");
        Path altXmlFile = dir.resolve("alt-output.xml");

        assertThat(runCli("init", xmlFile.toString(), "--base-currency", "EUR").exitCode(), is(0));

        CliRun addApple = runCli("--json", "securities", "add", xmlFile.toString(),
                        "--name", "Apple Inc.", "--isin", "US0378331005", "--ticker", "AAPL", "--currency", "USD");
        assertThat(addApple.stderr(), addApple.exitCode(), is(0));
        String appleUuid = addApple.jsonOut().getAsJsonObject("security").get("uuid").getAsString();

        CliRun addMsft = runCli("--json", "securities", "add", xmlFile.toString(),
                        "--name", "Microsoft Corp.", "--isin", "US5949181045", "--ticker", "MSFT", "--currency", "USD");
        assertThat(addMsft.stderr(), addMsft.exitCode(), is(0));
        String msftUuid = addMsft.jsonOut().getAsJsonObject("security").get("uuid").getAsString();

        CliRun addSap = runCli("--json", "securities", "add", xmlFile.toString(),
                        "--name", "SAP SE", "--isin", "DE0007164600", "--wkn", "716460", "--ticker", "SAP.DE",
                        "--currency", "EUR");
        assertThat(addSap.stderr(), addSap.exitCode(), is(0));
        String sapUuid = addSap.jsonOut().getAsJsonObject("security").get("uuid").getAsString();

        // Empty list
        CliRun emptyList = runCli("--json", "watchlists", "list", xmlFile.toString());
        assertThat(emptyList.stderr(), emptyList.exitCode(), is(0));
        assertThat(emptyList.jsonOut().getAsJsonArray("items").size(), is(0));

        // Create watchlist with positional name
        CliRun createTech = runCli("--json", "watchlists", "create", xmlFile.toString(), "Tech Stocks");
        assertThat(createTech.stderr(), createTech.exitCode(), is(0));
        assertThat(createTech.jsonOut().getAsJsonObject("watchlist").get("name").getAsString(), is("Tech Stocks"));
        assertThat(createTech.jsonOut().getAsJsonObject("watchlist").get("securityCount").getAsInt(), is(0));

        // Create watchlist with --name option and initial --security
        CliRun createEurope = runCli("--json", "watchlists", "create", xmlFile.toString(),
                        "--name", "Europe", "--security", "716460");
        assertThat(createEurope.stderr(), createEurope.exitCode(), is(0));
        assertThat(createEurope.jsonOut().getAsJsonObject("watchlist").get("securityCount").getAsInt(), is(1));
        assertThat(createEurope.jsonOut().getAsJsonObject("watchlist").getAsJsonArray("securityUuids").get(0)
                        .getAsString(), is(sapUuid));

        // Add securities via positional args (ticker & ISIN) and --security option
        CliRun addToTech = runCli("--json", "watchlists", "add", xmlFile.toString(), "Tech Stocks",
                        "AAPL", "US5949181045");
        assertThat(addToTech.stderr(), addToTech.exitCode(), is(0));
        assertThat(addToTech.jsonOut().get("addedCount").getAsInt(), is(2));
        assertThat(addToTech.jsonOut().getAsJsonObject("watchlist").get("securityCount").getAsInt(), is(2));

        // Re-adding already-present security is idempotent and does not duplicate
        CliRun reAdd = runCli("--json", "watchlists", "add", xmlFile.toString(), "tech stocks",
                        "--security", appleUuid, "--security", "SAP SE");
        assertThat(reAdd.stderr(), reAdd.exitCode(), is(0));
        assertThat(reAdd.jsonOut().get("addedCount").getAsInt(), is(1));
        assertThat(reAdd.jsonOut().getAsJsonArray("addedUuids").get(0).getAsString(), is(sapUuid));
        assertThat(reAdd.jsonOut().getAsJsonObject("watchlist").get("securityCount").getAsInt(), is(3));

        // List all watchlists (JSON & plain text)
        CliRun listAllJson = runCli("--json", "watchlists", "list", xmlFile.toString());
        assertThat(listAllJson.stderr(), listAllJson.exitCode(), is(0));
        JsonArray allItems = listAllJson.jsonOut().getAsJsonArray("items");
        assertThat(allItems.size(), is(2));
        assertThat(allItems.get(0).getAsJsonObject().get("name").getAsString(), is("Tech Stocks"));
        assertThat(allItems.get(0).getAsJsonObject().get("securityCount").getAsInt(), is(3));

        CliRun listAllText = runCli("watchlists", "list", xmlFile.toString());
        assertThat(listAllText.exitCode(), is(0));
        assertThat(listAllText.stdout(), containsString("Tech Stocks"));
        assertThat(listAllText.stdout(), containsString("Apple Inc."));
        assertThat(listAllText.stdout(), containsString("Europe"));

        // List single watchlist (case-insensitive) in JSON & text
        CliRun listOneJson = runCli("--json", "watchlists", "list", xmlFile.toString(), "tech stocks");
        assertThat(listOneJson.stderr(), listOneJson.exitCode(), is(0));
        assertThat(listOneJson.jsonOut().get("name").getAsString(), is("Tech Stocks"));
        assertThat(listOneJson.jsonOut().getAsJsonArray("securities").size(), is(3));

        CliRun listOneText = runCli("watchlists", "list", xmlFile.toString(), "Tech Stocks");
        assertThat(listOneText.exitCode(), is(0));
        assertThat(listOneText.stdout(), containsString("US0378331005"));
        assertThat(listOneText.stdout(), containsString("MSFT"));
        assertThat(listOneText.stdout(), containsString("SAP SE"));

        // Convert to binary (.portfolio) and verify watchlists round-trip cleanly
        assertThat(runCli("convert", xmlFile.toString(), binFile.toString()).exitCode(), is(0));

        CliRun binList = runCli("--json", "watchlists", "list", binFile.toString(), "Tech Stocks");
        assertThat(binList.stderr(), binList.exitCode(), is(0));
        assertThat(binList.jsonOut().get("securityCount").getAsInt(), is(3));

        // Remove one security by ticker and verify save options (-o / -f xml) leave binary unchanged
        CliRun rmToAlt = runCli("--json", "watchlists", "remove", binFile.toString(), "Tech Stocks", "AAPL",
                        "-o", altXmlFile.toString(), "-f", "xml");
        assertThat(rmToAlt.stderr(), rmToAlt.exitCode(), is(0));
        assertThat(rmToAlt.jsonOut().get("removedCount").getAsInt(), is(1));
        assertThat(rmToAlt.jsonOut().getAsJsonObject("saved").get("format").getAsString(), is("xml"));

        assertThat(runCli("--json", "watchlists", "list", binFile.toString(), "Tech Stocks")
                        .jsonOut().get("securityCount").getAsInt(), is(3));
        assertThat(runCli("--json", "watchlists", "list", altXmlFile.toString(), "Tech Stocks")
                        .jsonOut().get("securityCount").getAsInt(), is(2));

        // Remove in-place on binary using positional and --security
        CliRun rmOne = runCli("--json", "watchlists", "remove", binFile.toString(), "Tech Stocks", "MSFT");
        assertThat(rmOne.stderr(), rmOne.exitCode(), is(0));
        assertThat(rmOne.jsonOut().get("removedCount").getAsInt(), is(1));
        assertThat(rmOne.jsonOut().getAsJsonArray("removedUuids").get(0).getAsString(), is(msftUuid));
        assertThat(rmOne.jsonOut().getAsJsonObject("watchlist").get("securityCount").getAsInt(), is(2));

        // Removing a security not in watchlist is idempotent (removedCount == 0)
        CliRun rmNotMember = runCli("--json", "watchlists", "remove", binFile.toString(), "Tech Stocks",
                        "--security", "MSFT");
        assertThat(rmNotMember.stderr(), rmNotMember.exitCode(), is(0));
        assertThat(rmNotMember.jsonOut().get("removedCount").getAsInt(), is(0));

        // Remove all securities from watchlist
        CliRun rmAll = runCli("--json", "watchlists", "remove", binFile.toString(), "Tech Stocks", "--all");
        assertThat(rmAll.stderr(), rmAll.exitCode(), is(0));
        assertThat(rmAll.jsonOut().get("removedCount").getAsInt(), is(2));
        assertThat(rmAll.jsonOut().getAsJsonObject("watchlist").get("securityCount").getAsInt(), is(0));

        // Delete both watchlists (empty and non-empty); securities remain in portfolio
        CliRun delTech = runCli("--json", "watchlists", "delete", binFile.toString(), "Tech Stocks");
        assertThat(delTech.stderr(), delTech.exitCode(), is(0));
        assertThat(delTech.jsonOut().get("deletedName").getAsString(), is("Tech Stocks"));
        assertThat(delTech.jsonOut().get("securityCount").getAsInt(), is(0));

        CliRun delEurope = runCli("--json", "watchlists", "delete", binFile.toString(), "Europe");
        assertThat(delEurope.stderr(), delEurope.exitCode(), is(0));
        assertThat(delEurope.jsonOut().get("deletedName").getAsString(), is("Europe"));
        assertThat(delEurope.jsonOut().get("securityCount").getAsInt(), is(1));

        CliRun info = runCli("--json", "info", binFile.toString());
        assertThat(info.jsonOut().getAsJsonObject("counts").get("watchlists").getAsInt(), is(0));
        assertThat(info.jsonOut().getAsJsonObject("counts").get("securities").getAsInt(), is(3));
    }

    @Test
    public void testWatchlistErrorsValidationAndHelp() throws IOException
    {
        Path dir = temp.newFolder("wl-errors").toPath();
        Path file = dir.resolve("test.xml");

        assertThat(runCli("init", file.toString()).exitCode(), is(0));
        assertThat(runCli("securities", "add", file.toString(), "--name", "Acme", "--ticker", "ACME").exitCode(),
                        is(0));
        assertThat(runCli("watchlists", "create", file.toString(), "Core").exitCode(), is(0));

        // Help output
        CliRun globalHelp = runCli("--help");
        assertThat(globalHelp.exitCode(), is(0));
        assertThat(globalHelp.stdout(), containsString("watchlists"));

        CliRun cmdHelp = runCli("watchlists", "--help");
        assertThat(cmdHelp.exitCode(), is(0));
        assertThat(cmdHelp.stdout(), containsString("portfolio-cli watchlists"));

        // Missing & unknown subcommand
        assertThat(runCli("--json", "watchlists").exitCode(), is(CliException.EXIT_USAGE));
        assertThat(runCli("--json", "watchlists", "unknown", file.toString()).exitCode(), is(CliException.EXIT_USAGE));

        // Create validation & conflict errors
        assertThat(runCli("--json", "watchlists", "create", file.toString()).exitCode(), is(CliException.EXIT_USAGE));
        assertThat(runCli("--json", "watchlists", "create", file.toString(), "A", "--name", "B").exitCode(),
                        is(CliException.EXIT_USAGE));

        CliRun blankName = runCli("--json", "watchlists", "create", file.toString(), "   ");
        assertThat(blankName.exitCode(), is(CliException.EXIT_USAGE));
        assertThat(blankName.jsonErr().get("error").getAsString(), is("validation-error"));

        CliRun dupName = runCli("--json", "watchlists", "create", file.toString(), "core");
        assertThat(dupName.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(dupName.jsonErr().get("error").getAsString(), is("conflict"));

        // Not found errors
        CliRun missingWl = runCli("--json", "watchlists", "list", file.toString(), "DoesNotExist");
        assertThat(missingWl.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(missingWl.jsonErr().get("error").getAsString(), is("not-found"));

        CliRun deleteMissing = runCli("--json", "watchlists", "delete", file.toString(), "DoesNotExist");
        assertThat(deleteMissing.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(deleteMissing.jsonErr().get("error").getAsString(), is("not-found"));

        // Add/remove usage errors
        assertThat(runCli("--json", "watchlists", "add", file.toString(), "Core").exitCode(),
                        is(CliException.EXIT_USAGE));
        assertThat(runCli("--json", "watchlists", "remove", file.toString(), "Core").exitCode(),
                        is(CliException.EXIT_USAGE));
        assertThat(runCli("--json", "watchlists", "remove", file.toString(), "Core", "ACME", "--all").exitCode(),
                        is(CliException.EXIT_USAGE));

        // Add with one valid and one unknown security must fail cleanly without mutating the watchlist
        CliRun badSec = runCli("--json", "watchlists", "add", file.toString(), "Core", "ACME", "NO_SUCH_SEC");
        assertThat(badSec.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(badSec.jsonErr().get("error").getAsString(), is("not-found"));
        assertThat(runCli("--json", "watchlists", "list", file.toString(), "Core")
                        .jsonOut().get("securityCount").getAsInt(), is(0));

        // Ambiguous watchlists in a pre-existing file fail cleanly
        Path dupFile = dir.resolve("dup-watchlists.xml");
        Client client = new Client();
        Watchlist w1 = new Watchlist();
        w1.setName("Same");
        Watchlist w2 = new Watchlist();
        w2.setName("Same");
        client.addWatchlist(w1);
        client.addWatchlist(w2);
        ClientFactory.saveAs(client, dupFile.toFile(), null, java.util.EnumSet.of(SaveFlag.XML));

        CliRun ambig = runCli("--json", "watchlists", "list", dupFile.toString(), "Same");
        assertThat(ambig.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(ambig.jsonErr().get("error").getAsString(), is("ambiguous"));
    }
}
