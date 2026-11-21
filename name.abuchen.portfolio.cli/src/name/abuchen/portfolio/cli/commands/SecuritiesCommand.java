package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.JsonObject;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.EntityResolver;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.PortfolioFileService.SaveResult;
import name.abuchen.portfolio.cli.ValueParser;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;

@SuppressWarnings("nls")
public final class SecuritiesCommand implements Command
{
    @Override
    public String name()
    {
        return "securities";
    }

    @Override
    public String summary()
    {
        return "List, inspect, add, update, or delete securities / instruments";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli securities <subcommand> <file> [options]

                        Subcommands:
                          list <file>                     List securities
                            --include-retired             Include retired securities
                            --search <text>               Filter by substring in name, ISIN, WKN, or ticker

                          get <file> <id>                 Show details for one security (UUID, ISIN, WKN, ticker, or name)

                          add <file>                      Add a new security
                            --name <name>                 Security name (required)
                            --currency <CUR>              Currency code (default: portfolio base currency)
                            --isin <ISIN>                 ISIN identifier
                            --wkn <WKN>                   WKN identifier
                            --ticker <SYMBOL>             Ticker symbol
                            --note <text>                 Optional note
                            --feed <feed-id>              Historical quote feed ID (default: MANUAL)
                            --feed-url <url>              Optional quote feed URL
                            --retired <true|false>        Retired flag (default: false)

                          update <file> <id>              Update an existing security
                            --name <name>                 New security name
                            --currency <CUR>              New currency (only if security has no transactions)
                            --isin <ISIN> | --clear-isin
                            --wkn <WKN> | --clear-wkn
                            --ticker <SYM> | --clear-ticker
                            --note <text> | --clear-note
                            --feed <id> | --feed-url <url>
                            --retired <true|false>

                          delete <file> <id>              Delete a security
                            --force                       Allow deleting even if referenced by transactions/plans

                        Save options (for add, update, delete):
                          -o, --output <file>             Write result to a different file
                          -f, --format <fmt>              Save in a specific format (xml, binary, ...)
                          --backup                        Create a .backup copy before overwriting
                          --new-password[-env|-file]      Password when saving encrypted
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        if (args.isEmpty())
            throw CliException.usage("Missing subcommand for 'securities' (expected: list, get, add, update, delete)");

        String sub = args.get(0);
        List<String> rest = args.subList(1, args.size());

        switch (sub)
        {
            case "list":
                return list(ctx, rest);
            case "get":
                return get(ctx, rest);
            case "add":
                return add(ctx, rest);
            case "update":
                return update(ctx, rest);
            case "delete":
                return delete(ctx, rest);
            default:
                throw CliException.usage("Unknown 'securities' subcommand: " + sub
                                + " (expected: list, get, add, update, delete)");
        }
    }

    private int list(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().flag("include-retired").option("search").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        boolean includeRetired = parsed.has("include-retired");
        String search = parsed.has("search") ? parsed.get("search").trim().toLowerCase(Locale.ROOT) : null;

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        List<Security> securities = loaded.client().getSecurities().stream()
                        .filter(s -> includeRetired || !s.isRetired())
                        .filter(s -> matchesSearch(s, search))
                        .toList();

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.envelope(securities, JsonSerializer::security));
        }
        else
        {
            List<List<String>> rows = new ArrayList<>();
            for (Security s : securities)
            {
                String lastQuote = formatLastPrice(s);
                rows.add(List.of(
                                s.getUUID(),
                                s.getName() != null ? s.getName() : "",
                                s.getCurrencyCode() != null ? s.getCurrencyCode() : "",
                                s.getIsin() != null ? s.getIsin() : "",
                                s.getTickerSymbol() != null ? s.getTickerSymbol() : "",
                                lastQuote,
                                String.valueOf(s.getPrices().size()),
                                s.isRetired() ? "retired" : "active"));
            }
            ctx.printTable(List.of("UUID", "NAME", "CUR", "ISIN", "TICKER", "LAST PRICE", "PRICES", "STATUS"), rows);
        }

        return CliException.EXIT_OK;
    }

    private int get(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String id = parsed.requirePositional(1, "id");
        parsed.rejectExtraPositionals(2);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Security security = EntityResolver.resolveSecurity(loaded.client(), id);

        if (ctx.isJson())
        {
            ctx.printJson(JsonSerializer.security(security));
        }
        else
        {
            Map<String, String> info = new LinkedHashMap<>();
            info.put("UUID", security.getUUID());
            info.put("Name", security.getName());
            if (security.getCurrencyCode() != null)
                info.put("Currency", security.getCurrencyCode());
            if (security.getIsin() != null)
                info.put("ISIN", security.getIsin());
            if (security.getWkn() != null)
                info.put("WKN", security.getWkn());
            if (security.getTickerSymbol() != null)
                info.put("Ticker", security.getTickerSymbol());
            if (security.getFeed() != null)
                info.put("Feed", security.getFeed());
            if (security.getFeedURL() != null)
                info.put("Feed URL", security.getFeedURL());
            info.put("Historical Prices", String.valueOf(security.getPrices().size()));
            String lastPrice = formatLastPrice(security);
            if (!lastPrice.isEmpty())
                info.put("Last Price", lastPrice);
            info.put("Status", security.isRetired() ? "retired" : "active");
            if (security.getNote() != null)
                info.put("Note", security.getNote());
            ctx.printKeyValues(info);
        }

        return CliException.EXIT_OK;
    }

    private int add(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("name")
                        .option("currency")
                        .option("isin")
                        .option("wkn")
                        .option("ticker")
                        .option("note")
                        .option("feed")
                        .option("feed-url")
                        .option("retired")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        String name = parsed.require("name").trim();
        if (name.isEmpty())
            throw CliException.validation("Security --name must not be blank");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        String currency = parsed.has("currency")
                        ? ValueParser.parseCurrency("currency", parsed.get("currency"))
                        : loaded.client().getBaseCurrency();

        Security security = new Security(name, currency);
        if (parsed.has("isin"))
            security.setIsin(parsed.get("isin").trim());
        if (parsed.has("wkn"))
            security.setWkn(parsed.get("wkn").trim());
        if (parsed.has("ticker"))
            security.setTickerSymbol(parsed.get("ticker").trim());
        if (parsed.has("note"))
            security.setNote(parsed.get("note"));
        security.setFeed(parsed.getOrDefault("feed", "MANUAL"));
        if (parsed.has("feed-url"))
            security.setFeedURL(parsed.get("feed-url").trim());
        if (parsed.has("retired"))
            security.setRetired(ValueParser.parseBoolean("retired", parsed.get("retired")));

        loaded.client().addSecurity(security);
        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("security", JsonSerializer.security(security));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Added security '" + security.getName() + "' (" + security.getUUID() + ", "
                            + security.getCurrencyCode() + ") -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int update(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("name")
                        .option("currency")
                        .option("isin")
                        .flag("clear-isin")
                        .option("wkn")
                        .flag("clear-wkn")
                        .option("ticker")
                        .flag("clear-ticker")
                        .option("note")
                        .flag("clear-note")
                        .option("feed")
                        .option("feed-url")
                        .option("retired")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        String id = parsed.requirePositional(1, "id");
        parsed.rejectExtraPositionals(2);

        rejectMutualExclusion(parsed, "isin", "clear-isin");
        rejectMutualExclusion(parsed, "wkn", "clear-wkn");
        rejectMutualExclusion(parsed, "ticker", "clear-ticker");
        rejectMutualExclusion(parsed, "note", "clear-note");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Security security = EntityResolver.resolveSecurity(loaded.client(), id);

        if (parsed.has("name"))
        {
            String name = parsed.get("name").trim();
            if (name.isEmpty())
                throw CliException.validation("Security --name must not be blank");
            security.setName(name);
        }

        if (parsed.has("currency"))
        {
            String newCurrency = ValueParser.parseCurrency("currency", parsed.get("currency"));
            if (!newCurrency.equals(security.getCurrencyCode())
                            && EntityResolver.isTransactionReferencedBySecurity(loaded.client(), security))
            {
                throw CliException.conflict("Cannot change currency of security '" + security.getName()
                                + "' because it is referenced by existing transactions or investment plans");
            }
            security.setCurrencyCode(newCurrency);
        }

        if (parsed.has("isin"))
            security.setIsin(parsed.get("isin").trim());
        if (parsed.has("clear-isin"))
            security.setIsin(null);
        if (parsed.has("wkn"))
            security.setWkn(parsed.get("wkn").trim());
        if (parsed.has("clear-wkn"))
            security.setWkn(null);
        if (parsed.has("ticker"))
            security.setTickerSymbol(parsed.get("ticker").trim());
        if (parsed.has("clear-ticker"))
            security.setTickerSymbol(null);
        if (parsed.has("note"))
            security.setNote(parsed.get("note"));
        if (parsed.has("clear-note"))
            security.setNote(null);
        if (parsed.has("feed"))
            security.setFeed(parsed.get("feed").trim());
        if (parsed.has("feed-url"))
            security.setFeedURL(parsed.get("feed-url").trim());
        if (parsed.has("retired"))
            security.setRetired(ValueParser.parseBoolean("retired", parsed.get("retired")));

        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.add("security", JsonSerializer.security(security));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Updated security '" + security.getName() + "' (" + security.getUUID() + ") -> "
                            + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int delete(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().flag("force").withSaveOptions().parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String id = parsed.requirePositional(1, "id");
        parsed.rejectExtraPositionals(2);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Security security = EntityResolver.resolveSecurity(loaded.client(), id);

        if (EntityResolver.isTransactionReferencedBySecurity(loaded.client(), security) && !parsed.has("force"))
        {
            throw CliException.conflict("Security '" + security.getName()
                            + "' is referenced by transactions or investment plans. Pass --force to delete it along with all referencing transactions.");
        }

        loaded.client().removeSecurity(security);
        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("deletedUuid", security.getUUID());
            out.addProperty("deletedName", security.getName());
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Deleted security '" + security.getName() + "' (" + security.getUUID() + ") -> "
                            + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private static void rejectMutualExclusion(ArgParser.ParsedArgs parsed, String a, String b)
    {
        if (parsed.has(a) && parsed.has(b))
            throw CliException.usage("Cannot specify both --" + a + " and --" + b);
    }

    private static boolean matchesSearch(Security security, String query)
    {
        if (query == null || query.isEmpty())
            return true;
        return containsIgnoreCase(security.getName(), query)
                        || containsIgnoreCase(security.getIsin(), query)
                        || containsIgnoreCase(security.getWkn(), query)
                        || containsIgnoreCase(security.getTickerSymbol(), query);
    }

    private static boolean containsIgnoreCase(String value, String query)
    {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }

    private static String formatLastPrice(Security s)
    {
        if (s.getLatest() != null && s.getLatest().getDate() != null)
            return ValueParser.formatQuote(s.getLatest().getValue()) + " (" + s.getLatest().getDate() + ")";
        if (!s.getPrices().isEmpty())
        {
            SecurityPrice last = s.getPrices().get(s.getPrices().size() - 1);
            return ValueParser.formatQuote(last.getValue()) + " (" + last.getDate() + ")";
        }
        return "";
    }
}
