package name.abuchen.portfolio.cli;

import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

@SuppressWarnings("nls")
public class PortfolioCliReadWriteTest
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
        return runCli(Map.of(), "", null, args);
    }

    private CliRun runCli(Map<String, String> env, String stdinText, CliContext.PasswordPrompter prompter,
                    String... args)
    {
        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outBuf, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBuf, true, StandardCharsets.UTF_8);
        ByteArrayInputStream in = new ByteArrayInputStream(stdinText.getBytes(StandardCharsets.UTF_8));

        PortfolioCli cli = new PortfolioCli(out, err, in, env::get, prompter);
        int code = cli.run(args);
        return new CliRun(code, outBuf.toString(StandardCharsets.UTF_8), errBuf.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void testEndToEndWorkflowInXmlAndBinaryFormats() throws IOException
    {
        Path dir = temp.newFolder("e2e").toPath();
        Path xmlFile = dir.resolve("portfolio.xml");
        Path binFile = dir.resolve("portfolio.portfolio");
        Path xmlIdFile = dir.resolve("portfolio-id.xml");
        Path xmlZipFile = dir.resolve("portfolio.zip");
        Path binEncFile = dir.resolve("portfolio-encrypted.portfolio");
        Path xmlEncFile = dir.resolve("portfolio-xml-encrypted.portfolio");

        // 1. Initialize XML file with initial account & portfolio
        CliRun init = runCli("--json", "init", xmlFile.toString(),
                        "--base-currency", "EUR",
                        "--account", "Checking",
                        "--portfolio", "Main Depot");
        assertThat(init.stderr(), init.exitCode(), is(0));
        assertThat(init.jsonOut().get("format").getAsString(), is("xml"));
        assertTrue(Files.readString(xmlFile, StandardCharsets.UTF_8).contains("<client>"));

        // 2. Add a second USD cash account and a security
        CliRun addUsd = runCli("--json", "accounts", "add", xmlFile.toString(),
                        "--name", "USD Cash", "--currency", "USD", "--note", "Broker USD");
        assertThat(addUsd.stderr(), addUsd.exitCode(), is(0));

        CliRun addSec = runCli("--json", "securities", "add", xmlFile.toString(),
                        "--name", "Acme Corp", "--isin", "DE000ACME001", "--wkn", "ACME01",
                        "--ticker", "ACME.DE", "--currency", "EUR");
        assertThat(addSec.stderr(), addSec.exitCode(), is(0));
        String secUuid = addSec.jsonOut().getAsJsonObject("security").get("uuid").getAsString();

        // 3. Add historical prices (single + CSV import + JSON import)
        CliRun addPrice = runCli("--json", "prices", "add", xmlFile.toString(), "DE000ACME001",
                        "--date", "2024-01-15", "--value", "100.00");
        assertThat(addPrice.stderr(), addPrice.exitCode(), is(0));

        Path csvPrices = dir.resolve("prices.csv");
        Files.writeString(csvPrices, "Date;Close\n2024-06-30;115.50\n2024-12-31;125.00\n", StandardCharsets.UTF_8);
        CliRun impCsv = runCli("--json", "prices", "import", xmlFile.toString(), "ACME.DE",
                        "--input", csvPrices.toString());
        assertThat(impCsv.stderr(), impCsv.exitCode(), is(0));
        assertThat(impCsv.jsonOut().get("updatedCount").getAsInt(), is(2));

        Path jsonPrices = dir.resolve("prices.json");
        Files.writeString(jsonPrices, "[{\"date\":\"2025-01-15\",\"value\":\"130.25\"}]", StandardCharsets.UTF_8);
        CliRun impJson = runCli("--json", "prices", "import", xmlFile.toString(), secUuid,
                        "--input", jsonPrices.toString());
        assertThat(impJson.stderr(), impJson.exitCode(), is(0));
        assertThat(impJson.jsonOut().get("totalPrices").getAsInt(), is(4));

        // 4. Record deposit, buy (with fees & taxes), dividend, partial sell
        CliRun deposit = runCli("--json", "transactions", "add-account", xmlFile.toString(),
                        "--account", "Checking", "--type", "DEPOSIT", "--date", "2024-01-10",
                        "--amount", "5000.00", "--note", "Initial funding");
        assertThat(deposit.stderr(), deposit.exitCode(), is(0));

        CliRun buy = runCli("--json", "transactions", "add-portfolio", xmlFile.toString(),
                        "--portfolio", "Main Depot", "--type", "BUY", "--security", "DE000ACME001",
                        "--date", "2024-01-15T10:30:00", "--shares", "20", "--amount", "2015.00",
                        "--fees", "10.00", "--taxes", "5.00", "--note", "First buy");
        assertThat(buy.stderr(), buy.exitCode(), is(0));
        assertThat(buy.jsonOut().getAsJsonObject("transaction").get("units").getAsJsonArray().size(), is(2));

        CliRun dividend = runCli("--json", "transactions", "add-account", xmlFile.toString(),
                        "--account", "Checking", "--type", "DIVIDENDS", "--security", "ACME.DE",
                        "--date", "2024-06-20", "--ex-date", "2024-06-15", "--shares", "20",
                        "--amount", "40.00", "--taxes", "10.00");
        assertThat(dividend.stderr(), dividend.exitCode(), is(0));

        CliRun sell = runCli("--json", "transactions", "add-portfolio", xmlFile.toString(),
                        "--portfolio", "Main Depot", "--type", "SELL", "--security", "Acme Corp",
                        "--date", "2024-12-31", "--shares", "5", "--amount", "620.00", "--fees", "5.00");
        assertThat(sell.stderr(), sell.exitCode(), is(0));

        // 5. Convert XML -> Binary (.portfolio) and verify binary signature & full data fidelity
        CliRun toBin = runCli("--json", "convert", xmlFile.toString(), binFile.toString());
        assertThat(toBin.stderr(), toBin.exitCode(), is(0));
        assertThat(toBin.jsonOut().get("format").getAsString(), is("binary"));
        byte[] binBytes = Files.readAllBytes(binFile);
        assertThat(binBytes[0], is((byte) 'P'));
        assertThat(binBytes[1], is((byte) 'K'));

        // Verify info on binary file
        CliRun binInfo = runCli("--json", "info", binFile.toString());
        assertThat(binInfo.stderr(), binInfo.exitCode(), is(0));
        JsonObject infoJson = binInfo.jsonOut();
        assertThat(infoJson.get("format").getAsString(), is("binary"));
        assertThat(infoJson.get("binary").getAsBoolean(), is(true));
        assertThat(infoJson.get("encrypted").getAsBoolean(), is(false));
        assertThat(infoJson.getAsJsonObject("counts").get("accounts").getAsInt(), is(2));
        assertThat(infoJson.getAsJsonObject("counts").get("portfolios").getAsInt(), is(1));
        assertThat(infoJson.getAsJsonObject("counts").get("securities").getAsInt(), is(1));
        assertThat(infoJson.getAsJsonObject("counts").get("deduplicatedTransactions").getAsInt(), is(4));
        assertThat(infoJson.getAsJsonObject("counts").get("historicalPrices").getAsInt(), is(4));

        // 6. Convert Binary -> XML-ID, XML-ZIP, Binary-AES256, XML-AES256
        assertThat(runCli("convert", binFile.toString(), xmlIdFile.toString(), "--format", "xml-id").exitCode(), is(0));
        assertTrue(Files.readString(xmlIdFile, StandardCharsets.UTF_8).contains("<client id="));
        assertThat(runCli("--json", "info", xmlIdFile.toString()).jsonOut().get("format").getAsString(), is("xml-id"));

        assertThat(runCli("convert", binFile.toString(), xmlZipFile.toString()).exitCode(), is(0));
        assertThat(runCli("--json", "info", xmlZipFile.toString()).jsonOut().get("format").getAsString(),
                        is("xml-zip"));

        CliRun toBinEnc = runCli("--json", "convert", binFile.toString(), binEncFile.toString(),
                        "--format", "binary-aes256", "--new-password", "s3cr3t!");
        assertThat(toBinEnc.stderr(), toBinEnc.exitCode(), is(0));
        assertThat(toBinEnc.jsonOut().get("format").getAsString(), is("binary-aes256"));
        byte[] encHeader = Files.readAllBytes(binEncFile);
        assertThat(new String(encHeader, 0, 9, StandardCharsets.US_ASCII), is("PORTFOLIO"));

        CliRun toXmlEnc = runCli("--json", "convert", binEncFile.toString(), xmlEncFile.toString(),
                        "--password", "s3cr3t!", "--format", "xml-aes256", "--new-password", "xmlpwd");
        assertThat(toXmlEnc.stderr(), toXmlEnc.exitCode(), is(0));
        assertThat(toXmlEnc.jsonOut().get("format").getAsString(), is("xml-aes256"));

        // 7. Verify encrypted binary mutation preserves encryption & format in-place
        CliRun mutEnc = runCli("--json", "accounts", "add", binEncFile.toString(),
                        "--name", "Savings", "--currency", "EUR", "--password", "s3cr3t!", "--backup");
        assertThat(mutEnc.stderr(), mutEnc.exitCode(), is(0));
        assertThat(mutEnc.jsonOut().getAsJsonObject("saved").get("format").getAsString(), is("binary-aes256"));
        assertTrue(Files.exists(dir.resolve("portfolio-encrypted.portfolio.backup")));

        CliRun encAccs = runCli("--json", "accounts", "list", binEncFile.toString(), "-p", "s3cr3t!");
        assertThat(encAccs.stderr(), encAccs.exitCode(), is(0));
        assertThat(encAccs.jsonOut().getAsJsonArray("items").size(), is(3));

        // 8. Verify Holdings, Performance, Trades, Validate on binary file
        // Checking balance after 2024-12-31: 5000 - 2015 + 40 + 620 = 3645.00 EUR
        // Remaining shares: 20 - 5 = 15 @ 125.00 EUR = 1875.00 EUR -> Total = 5520.00 EUR
        CliRun holdings = runCli("--json", "holdings", binFile.toString(), "--date", "2024-12-31");
        assertThat(holdings.stderr(), holdings.exitCode(), is(0));
        assertThat(holdings.jsonOut().getAsJsonObject("totalAssets").get("value").getAsString(), is("5520.00"));

        CliRun perf = runCli("--json", "performance", binFile.toString(),
                        "--from", "2024-01-01", "--to", "2024-12-31");
        assertThat(perf.stderr(), perf.exitCode(), is(0));
        assertThat(perf.jsonOut().getAsJsonObject("closingValue").get("value").getAsString(), is("5520.00"));
        assertThat(perf.jsonOut().getAsJsonObject("earnings").get("value").getAsString(), is("50.00"));

        CliRun trades = runCli("--json", "trades", binFile.toString(), "--status", "closed");
        assertThat(trades.stderr(), trades.exitCode(), is(0));
        JsonArray closedTrades = trades.jsonOut().getAsJsonArray("items");
        assertThat(closedTrades.size(), is(1));
        assertThat(closedTrades.get(0).getAsJsonObject().get("status").getAsString(), is("closed"));

        CliRun validate = runCli("--json", "validate", binFile.toString(), "--strict");
        assertThat(validate.stderr(), validate.exitCode(), is(0));
        assertThat(validate.jsonOut().get("valid").getAsBoolean(), is(true));

        // 9. Verify Exports (CSV & JSON) from binary file
        Path txCsv = dir.resolve("tx.csv");
        Path secCsv = dir.resolve("sec.csv");
        Path pxCsv = dir.resolve("px.csv");
        Path fullJson = dir.resolve("export.json");

        assertThat(runCli("export", "transactions", binFile.toString(), "-o", txCsv.toString()).exitCode(), is(0));
        assertThat(runCli("export", "securities", binFile.toString(), "-o", secCsv.toString()).exitCode(), is(0));
        assertThat(runCli("export", "prices", binFile.toString(), "ACME.DE", "-o", pxCsv.toString()).exitCode(), is(0));
        assertThat(runCli("export", "json", binFile.toString(), "-o", fullJson.toString()).exitCode(), is(0));

        assertTrue(Files.size(txCsv) > 0);
        assertTrue(Files.readString(secCsv, StandardCharsets.UTF_8).contains("DE000ACME001"));
        assertTrue(Files.readString(pxCsv, StandardCharsets.UTF_8).contains("2024-12-31"));
        assertThat(JsonParser.parseString(Files.readString(fullJson, StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonArray("securities").size(), is(1));
    }

    @Test
    public void testTransfersDeletionsAndMutatingOutputFormatSwitch() throws IOException
    {
        Path dir = temp.newFolder("mutations").toPath();
        Path file = dir.resolve("work.portfolio");
        Path convertedOut = dir.resolve("work-after-mutation.xml");

        assertThat(runCli("init", file.toString(), "--base-currency", "EUR",
                        "--account", "AccA", "--portfolio", "PortA").exitCode(), is(0));
        assertThat(runCli("accounts", "add", file.toString(), "--name", "AccB", "--currency", "USD").exitCode(), is(0));
        assertThat(runCli("portfolios", "add", file.toString(), "--name", "PortB",
                        "--reference-account", "AccA").exitCode(), is(0));
        assertThat(runCli("securities", "add", file.toString(), "--name", "ETF World",
                        "--isin", "IE00B4L5Y983", "--currency", "EUR").exitCode(), is(0));

        // Delivery inbound + portfolio transfer + cross-currency account transfer
        assertThat(runCli("transactions", "add-portfolio", file.toString(),
                        "--portfolio", "PortA", "--type", "DELIVERY_INBOUND", "--security", "IE00B4L5Y983",
                        "--date", "2024-02-01", "--shares", "10", "--amount", "800.00").exitCode(), is(0));

        CliRun portTransfer = runCli("--json", "transactions", "transfer-portfolio", file.toString(),
                        "--from", "PortA", "--to", "PortB", "--security", "IE00B4L5Y983",
                        "--date", "2024-03-01", "--shares", "4", "--amount", "340.00", "--note", "Rebalance");
        assertThat(portTransfer.stderr(), portTransfer.exitCode(), is(0));
        String portTxUuid = portTransfer.jsonOut().getAsJsonObject("transaction").get("uuid").getAsString();

        CliRun accTransfer = runCli("--json", "transactions", "transfer-account", file.toString(),
                        "--from", "AccA", "--to", "AccB", "--date", "2024-03-05",
                        "--amount", "100.00", "--to-amount", "108.50", "--note", "FX transfer");
        assertThat(accTransfer.stderr(), accTransfer.exitCode(), is(0));

        // Verify delete-protection on referenced security and account
        CliRun blockedSecDel = runCli("--json", "securities", "delete", file.toString(), "IE00B4L5Y983");
        assertThat(blockedSecDel.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(blockedSecDel.jsonErr().get("error").getAsString(), is("conflict"));

        CliRun blockedAccCurr = runCli("--json", "accounts", "update", file.toString(), "AccA", "--currency", "CHF");
        assertThat(blockedAccCurr.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(blockedAccCurr.jsonErr().get("error").getAsString(), is("conflict"));

        // Delete portfolio transfer (removes both outbound and inbound) and save into XML format via -o & -f!
        CliRun delTx = runCli("--json", "transactions", "delete", file.toString(), portTxUuid,
                        "-o", convertedOut.toString(), "-f", "xml");
        assertThat(delTx.stderr(), delTx.exitCode(), is(0));
        assertTrue(delTx.jsonOut().has("deletedCounterpartyUuid"));
        assertThat(delTx.jsonOut().getAsJsonObject("saved").get("format").getAsString(), is("xml"));

        // Original binary still has 3 deduplicated txs, new XML has 2
        assertThat(runCli("--json", "transactions", "list", file.toString())
                        .jsonOut().getAsJsonArray("items").size(), is(3));
        assertThat(runCli("--json", "transactions", "list", convertedOut.toString())
                        .jsonOut().getAsJsonArray("items").size(), is(2));
    }

    @Test
    public void testPasswordSourcesAndErrorHandling() throws IOException
    {
        Path dir = temp.newFolder("pwd").toPath();
        Path encFile = dir.resolve("secret.portfolio");
        Path pwdFile = dir.resolve("pass.txt");
        Files.writeString(pwdFile, "top-secret-42\n", StandardCharsets.UTF_8);

        // Init encrypted via password-env
        CliRun init = runCli(Map.of("PP_SECRET", "top-secret-42"), "", null,
                        "--json", "init", encFile.toString(),
                        "--format", "binary-aes256", "--password-env", "PP_SECRET");
        assertThat(init.stderr(), init.exitCode(), is(0));

        // Reading without password fails with EXIT_USAGE / password-required
        CliRun noPwd = runCli("--json", "info", encFile.toString());
        assertThat(noPwd.exitCode(), is(CliException.EXIT_USAGE));
        assertThat(noPwd.jsonErr().get("error").getAsString(), is("password-required"));

        // Reading with wrong password fails with EXIT_ERROR
        CliRun wrongPwd = runCli("--json", "info", encFile.toString(), "--password", "wrong");
        assertThat(wrongPwd.exitCode(), is(CliException.EXIT_ERROR));

        // Reading via --password-file succeeds
        CliRun viaFile = runCli("--json", "info", encFile.toString(), "--password-file", pwdFile.toString());
        assertThat(viaFile.stderr(), viaFile.exitCode(), is(0));
        assertThat(viaFile.jsonOut().get("format").getAsString(), is("binary-aes256"));

        // Reading via --password-stdin succeeds
        CliRun viaStdin = runCli(Map.of(), "top-secret-42\n", null,
                        "--json", "info", encFile.toString(), "--password-stdin");
        assertThat(viaStdin.stderr(), viaStdin.exitCode(), is(0));

        // Reading via interactive console prompter succeeds
        CliRun viaPrompt = runCli(Map.of(), "", msg -> "top-secret-42".toCharArray(),
                        "--json", "info", encFile.toString());
        assertThat(viaPrompt.stderr(), viaPrompt.exitCode(), is(0));
    }

    @Test
    public void testHelpVersionAndTableOutput() throws IOException
    {
        CliRun help = runCli("--help");
        assertThat(help.exitCode(), is(0));
        assertThat(help.stdout(), containsString("Portfolio Performance Headless CLI"));
        assertThat(help.stdout(), containsString("binary-aes256"));

        CliRun cmdHelp = runCli("convert", "--help");
        assertThat(cmdHelp.exitCode(), is(0));
        assertThat(cmdHelp.stdout(), containsString("portfolio-cli convert"));

        CliRun version = runCli("--version", "--json");
        assertThat(version.exitCode(), is(0));
        assertThat(version.jsonOut().get("program").getAsString(), is("portfolio-cli"));

        Path dir = temp.newFolder("text").toPath();
        Path xml = dir.resolve("sample.xml");
        assertThat(runCli("init", xml.toString(), "--account", "Cash", "--portfolio", "Depot").exitCode(), is(0));

        CliRun infoText = runCli("info", xml.toString());
        assertThat(infoText.exitCode(), is(0));
        assertThat(infoText.stdout(), containsString("Base Currency:"));
        assertThat(infoText.stdout(), containsString("EUR"));

        CliRun accTable = runCli("accounts", "list", xml.toString());
        assertThat(accTable.exitCode(), is(0));
        assertThat(accTable.stdout(), containsString("Cash"));

        CliRun unknown = runCli("no-such-command");
        assertThat(unknown.exitCode(), is(CliException.EXIT_USAGE));
    }

    @Test
    public void testCrudUpdatesDeletesPriceRemovalAndAmbiguityHandling() throws IOException
    {
        Path dir = temp.newFolder("crud").toPath();
        Path file = dir.resolve("crud.portfolio");

        assertThat(runCli("init", file.toString(), "--base-currency", "EUR",
                        "--account", "Cash", "--portfolio", "Depot").exitCode(), is(0));

        // Add two securities with the same name to verify ambiguity protection
        CliRun s1 = runCli("--json", "securities", "add", file.toString(),
                        "--name", "Duplicate Name", "--isin", "US0000000001", "--ticker", "DUP1", "--note", "first");
        assertThat(s1.exitCode(), is(0));
        String s1Uuid = s1.jsonOut().getAsJsonObject("security").get("uuid").getAsString();

        CliRun s2 = runCli("--json", "securities", "add", file.toString(),
                        "--name", "Duplicate Name", "--isin", "US0000000002", "--ticker", "DUP2");
        assertThat(s2.exitCode(), is(0));

        // Resolving by ambiguous name must fail cleanly
        CliRun ambig = runCli("--json", "securities", "get", file.toString(), "Duplicate Name");
        assertThat(ambig.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(ambig.jsonErr().get("error").getAsString(), is("ambiguous"));

        // Update security by ISIN, clear note & ticker, retire then delete
        CliRun updSec = runCli("--json", "securities", "update", file.toString(), "US0000000001",
                        "--name", "Renamed Sec", "--clear-note", "--clear-ticker", "--retired", "true");
        assertThat(updSec.stderr(), updSec.exitCode(), is(0));
        JsonObject secJson = updSec.jsonOut().getAsJsonObject("security");
        assertThat(secJson.get("name").getAsString(), is("Renamed Sec"));
        assertThat(secJson.get("retired").getAsBoolean(), is(true));
        assertThat(secJson.has("note"), is(false));
        assertThat(secJson.has("tickerSymbol"), is(false));

        // Add multiple prices and test remove by date, range, and --all
        assertThat(runCli("prices", "add", file.toString(), s1Uuid, "--date", "2024-01-01", "--value", "10.00")
                        .exitCode(), is(0));
        assertThat(runCli("prices", "add", file.toString(), s1Uuid, "--date", "2024-02-01", "--value", "11.00")
                        .exitCode(), is(0));
        assertThat(runCli("prices", "add", file.toString(), s1Uuid, "--date", "2024-03-01", "--value", "12.00")
                        .exitCode(), is(0));
        assertThat(runCli("prices", "add", file.toString(), s1Uuid, "--date", "2024-04-01", "--value", "13.00")
                        .exitCode(), is(0));

        // --no-overwrite preserves existing value
        assertThat(runCli("prices", "add", file.toString(), s1Uuid, "--date", "2024-01-01", "--value", "99.99",
                        "--no-overwrite").exitCode(), is(0));
        CliRun pxList = runCli("--json", "prices", "list", file.toString(), s1Uuid, "--from", "2024-01-01",
                        "--to", "2024-01-01");
        assertThat(pxList.jsonOut().getAsJsonArray("items").get(0).getAsJsonObject().get("value").getAsString(),
                        is("10"));

        // Remove exact date
        CliRun rmOne = runCli("--json", "prices", "remove", file.toString(), s1Uuid, "--date", "2024-02-01");
        assertThat(rmOne.exitCode(), is(0));
        assertThat(rmOne.jsonOut().get("removedCount").getAsInt(), is(1));
        assertThat(rmOne.jsonOut().get("remainingPrices").getAsInt(), is(3));

        // Remove range
        CliRun rmRange = runCli("--json", "prices", "remove", file.toString(), s1Uuid,
                        "--from", "2024-03-01", "--to", "2024-04-01");
        assertThat(rmRange.exitCode(), is(0));
        assertThat(rmRange.jsonOut().get("removedCount").getAsInt(), is(2));
        assertThat(rmRange.jsonOut().get("remainingPrices").getAsInt(), is(1));

        // Remove all
        CliRun rmAll = runCli("--json", "prices", "remove", file.toString(), s1Uuid, "--all");
        assertThat(rmAll.exitCode(), is(0));
        assertThat(rmAll.jsonOut().get("remainingPrices").getAsInt(), is(0));

        // Delete unreferenced security, portfolio, account cleanly
        assertThat(runCli("securities", "delete", file.toString(), s1Uuid).exitCode(), is(0));
        assertThat(runCli("portfolios", "update", file.toString(), "Depot", "--name", "Main Depot",
                        "--note", "Updated").exitCode(), is(0));
        assertThat(runCli("portfolios", "delete", file.toString(), "Main Depot").exitCode(), is(0));
        assertThat(runCli("accounts", "update", file.toString(), "Cash", "--currency", "USD").exitCode(), is(0));
        assertThat(runCli("accounts", "delete", file.toString(), "Cash").exitCode(), is(0));

        CliRun finalInfo = runCli("--json", "info", file.toString());
        assertThat(finalInfo.jsonOut().getAsJsonObject("counts").get("accounts").getAsInt(), is(0));
        assertThat(finalInfo.jsonOut().getAsJsonObject("counts").get("portfolios").getAsInt(), is(0));
        assertThat(finalInfo.jsonOut().getAsJsonObject("counts").get("securities").getAsInt(), is(1));
    }

    @Test
    public void testForexTransactionFilteringMultiCurrencyHoldingsAndStrictValidation() throws IOException
    {
        Path dir = temp.newFolder("forex").toPath();
        Path file = dir.resolve("multi.portfolio");
        Path xmlCopy = dir.resolve("multi.xml");

        assertThat(runCli("init", file.toString(), "--base-currency", "EUR",
                        "--account", "EUR Cash", "--portfolio", "Global Depot").exitCode(), is(0));
        assertThat(runCli("securities", "add", file.toString(),
                        "--name", "US Tech Corp", "--ticker", "USTC", "--currency", "USD").exitCode(), is(0));
        assertThat(runCli("prices", "add", file.toString(), "USTC",
                        "--date", "2024-06-01", "--value", "108.36").exitCode(), is(0));

        assertThat(runCli("transactions", "add-account", file.toString(),
                        "--account", "EUR Cash", "--type", "DEPOSIT", "--date", "2024-01-01",
                        "--amount", "2000.00").exitCode(), is(0));

        // Buy USD security from EUR cash account with forex gross value unit
        CliRun fxBuy = runCli("--json", "transactions", "add-portfolio", file.toString(),
                        "--portfolio", "Global Depot", "--type", "BUY", "--security", "USTC",
                        "--date", "2024-05-01", "--shares", "10", "--amount", "1005.00", "--fees", "5.00",
                        "--forex-currency", "USD", "--forex-amount", "1083.60", "--exchange-rate", "0.92284976");
        assertThat(fxBuy.stderr(), fxBuy.exitCode(), is(0));

        // Round-trip through XML and verify forex unit survived
        assertThat(runCli("convert", file.toString(), xmlCopy.toString()).exitCode(), is(0));
        CliRun filtered = runCli("--json", "transactions", "list", xmlCopy.toString(),
                        "--security", "USTC", "--type", "BUY", "--from", "2024-04-01", "--to", "2024-06-01",
                        "--limit", "5");
        assertThat(filtered.stderr(), filtered.exitCode(), is(0));
        JsonArray items = filtered.jsonOut().getAsJsonArray("items");
        assertThat(items.size(), is(1));
        assertThat(items.get(0).getAsJsonObject().getAsJsonArray("units").size(), is(2));

        // Holdings in EUR converts USD position via ECB exchange rate provider (not 1:1)
        CliRun holdings = runCli("--json", "holdings", file.toString(), "--date", "2024-06-01");
        assertThat(holdings.stderr(), holdings.exitCode(), is(0));
        JsonArray positions = holdings.jsonOut().getAsJsonArray("items");
        JsonObject secPos = positions.get(0).getAsJsonObject().get("type").getAsString().equals("security")
                        ? positions.get(0).getAsJsonObject()
                        : positions.get(1).getAsJsonObject();
        assertTrue(secPos.has("localValuation"));
        assertThat(secPos.getAsJsonObject("localValuation").get("currency").getAsString(), is("USD"));
        assertThat(secPos.getAsJsonObject("valuation").get("currency").getAsString(), is("EUR"));
        // Default ECB EUR/USD rate is 1.0836 -> 10 * 108.36 USD = 1083.60 USD -> 1000.00 EUR
        assertThat(secPos.getAsJsonObject("valuation").get("value").getAsString(), is("1000.00"));

        // Introduce an oversell (sell 20 shares when only 10 held) -> validate --strict must detect it and exit 1
        assertThat(runCli("transactions", "add-portfolio", file.toString(),
                        "--portfolio", "Global Depot", "--type", "SELL", "--security", "USTC",
                        "--date", "2024-06-15", "--shares", "20", "--amount", "2000.00").exitCode(), is(0));

        CliRun strictVal = runCli("--json", "validate", file.toString(), "--strict");
        assertThat(strictVal.exitCode(), is(CliException.EXIT_ERROR));
        assertThat(strictVal.jsonOut().get("valid").getAsBoolean(), is(false));
        assertTrue(strictVal.jsonOut().get("issueCount").getAsInt() > 0);
    }
}
