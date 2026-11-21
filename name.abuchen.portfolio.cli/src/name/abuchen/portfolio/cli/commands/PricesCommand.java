package name.abuchen.portfolio.cli.commands;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.EntityResolver;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.PortfolioFileService.SaveResult;
import name.abuchen.portfolio.cli.ValueParser;
import name.abuchen.portfolio.model.LatestSecurityPrice;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;

@SuppressWarnings("nls")
public final class PricesCommand implements Command
{
    @Override
    public String name()
    {
        return "prices";
    }

    @Override
    public String summary()
    {
        return "List, add, batch-import, or remove historical security prices";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli prices <subcommand> <file> <security> [options]

                        Subcommands:
                          list <file> <security>          List historical prices
                            --from <YYYY-MM-DD>           Filter prices on or after date
                            --to <YYYY-MM-DD>             Filter prices on or before date
                            --limit <N>                   Show only the most recent N prices

                          add <file> <security>           Add or update a security price
                            --date <YYYY-MM-DD>           Quote date (required)
                            --value <decimal>             Quote value (required)
                            --latest                      Also update the security's latest quote
                            --no-overwrite                Keep existing price if date already exists

                          import <file> <security>        Batch-import prices from CSV or JSON
                            --input <path>                Input CSV or JSON file (required)
                            --delimiter <char>            CSV delimiter (default: auto-detect ',' or ';')
                            --no-overwrite                Do not overwrite existing dates

                          remove <file> <security>        Remove historical prices
                            --date <YYYY-MM-DD>           Remove price on exact date
                            --from <YYYY-MM-DD>           Remove prices from date (inclusive)
                            --to <YYYY-MM-DD>             Remove prices up to date (inclusive)
                            --all                         Remove all historical prices

                        Save options (for add, import, remove):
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
            throw CliException.usage("Missing subcommand for 'prices' (expected: list, add, import, remove)");

        String sub = args.get(0);
        List<String> rest = args.subList(1, args.size());

        switch (sub)
        {
            case "list":
                return list(ctx, rest);
            case "add":
                return add(ctx, rest);
            case "import":
                return importPrices(ctx, rest);
            case "remove":
                return remove(ctx, rest);
            default:
                throw CliException.usage("Unknown 'prices' subcommand: " + sub
                                + " (expected: list, add, import, remove)");
        }
    }

    private int list(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().option("from").option("to").option("limit").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        String secId = parsed.requirePositional(1, "security");
        parsed.rejectExtraPositionals(2);

        LocalDate from = parsed.has("from") ? ValueParser.parseDate("from", parsed.get("from")) : null;
        LocalDate to = parsed.has("to") ? ValueParser.parseDate("to", parsed.get("to")) : null;
        Integer limit = parsed.has("limit") ? ValueParser.parsePositiveInt("limit", parsed.get("limit")) : null;

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Security security = EntityResolver.resolveSecurity(loaded.client(), secId);

        List<SecurityPrice> prices = security.getPrices().stream()
                        .filter(p -> from == null || !p.getDate().isBefore(from))
                        .filter(p -> to == null || !p.getDate().isAfter(to))
                        .toList();

        if (limit != null && prices.size() > limit)
            prices = prices.subList(prices.size() - limit, prices.size());

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("securityUuid", security.getUUID());
            out.addProperty("securityName", security.getName());
            if (security.getCurrencyCode() != null)
                out.addProperty("currency", security.getCurrencyCode());
            JsonArray items = new JsonArray();
            for (SecurityPrice price : prices)
                items.add(JsonSerializer.price(price, security.getCurrencyCode()));
            out.add("items", items);
            ctx.printJson(out);
        }
        else
        {
            List<List<String>> rows = new ArrayList<>();
            for (SecurityPrice price : prices)
            {
                rows.add(List.of(
                                price.getDate().toString(),
                                ValueParser.formatQuote(price.getValue()),
                                security.getCurrencyCode() != null ? security.getCurrencyCode() : ""));
            }
            ctx.printTable(List.of("DATE", "VALUE", "CURRENCY"), rows);
        }

        return CliException.EXIT_OK;
    }

    private int add(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("date")
                        .option("value")
                        .flag("latest")
                        .flag("no-overwrite")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        String secId = parsed.requirePositional(1, "security");
        parsed.rejectExtraPositionals(2);

        LocalDate date = ValueParser.parseDate("date", parsed.require("date"));
        long value = ValueParser.parseQuote("value", parsed.require("value"), false);
        boolean overwrite = !parsed.has("no-overwrite");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Security security = EntityResolver.resolveSecurity(loaded.client(), secId);

        SecurityPrice price = new SecurityPrice(date, value);
        boolean updated = security.addPrice(price, overwrite);

        if (parsed.has("latest"))
        {
            security.setLatest(new LatestSecurityPrice(date, value, LatestSecurityPrice.NOT_AVAILABLE,
                            LatestSecurityPrice.NOT_AVAILABLE, LatestSecurityPrice.NOT_AVAILABLE));
            updated = true;
        }

        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("securityUuid", security.getUUID());
            out.addProperty("securityName", security.getName());
            out.addProperty("updated", updated);
            out.add("price", JsonSerializer.price(price, security.getCurrencyCode()));
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine((updated ? "Set" : "Kept existing") + " price for '" + security.getName() + "' on " + date
                            + " = " + ValueParser.formatQuote(value) + " -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int importPrices(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("input", "i")
                        .option("delimiter")
                        .flag("no-overwrite")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        String secId = parsed.requirePositional(1, "security");
        parsed.rejectExtraPositionals(2);

        Path inputPath = Path.of(parsed.require("input")).toAbsolutePath().normalize();
        if (!Files.isRegularFile(inputPath))
            throw CliException.io("Price input file not found: " + inputPath);

        boolean overwrite = !parsed.has("no-overwrite");
        String delimiterOpt = parsed.get("delimiter");

        List<SecurityPrice> imported = parsePriceFile(inputPath, delimiterOpt);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Security security = EntityResolver.resolveSecurity(loaded.client(), secId);

        int applied = 0;
        for (SecurityPrice price : imported)
        {
            if (security.addPrice(price, overwrite))
                applied++;
        }

        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("securityUuid", security.getUUID());
            out.addProperty("securityName", security.getName());
            out.addProperty("parsedCount", imported.size());
            out.addProperty("updatedCount", applied);
            out.addProperty("totalPrices", security.getPrices().size());
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Imported " + applied + " / " + imported.size() + " price(s) into '" + security.getName()
                            + "' (total: " + security.getPrices().size() + ") -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private int remove(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("date")
                        .option("from")
                        .option("to")
                        .flag("all")
                        .withSaveOptions()
                        .parse(args);

        Path file = Path.of(parsed.requirePositional(0, "file"));
        String secId = parsed.requirePositional(1, "security");
        parsed.rejectExtraPositionals(2);

        boolean all = parsed.has("all");
        LocalDate exactDate = parsed.has("date") ? ValueParser.parseDate("date", parsed.get("date")) : null;
        LocalDate from = parsed.has("from") ? ValueParser.parseDate("from", parsed.get("from")) : null;
        LocalDate to = parsed.has("to") ? ValueParser.parseDate("to", parsed.get("to")) : null;

        if (!all && exactDate == null && from == null && to == null)
            throw CliException.usage("Specify --date, --from/--to, or --all to remove prices");

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        Security security = EntityResolver.resolveSecurity(loaded.client(), secId);

        int before = security.getPrices().size();
        if (all)
        {
            security.removeAllPrices();
        }
        else
        {
            List<SecurityPrice> toRemove = security.getPrices().stream().filter(p -> {
                if (exactDate != null)
                    return exactDate.equals(p.getDate());
                boolean afterFrom = from == null || !p.getDate().isBefore(from);
                boolean beforeTo = to == null || !p.getDate().isAfter(to);
                return afterFrom && beforeTo;
            }).toList();

            for (SecurityPrice p : toRemove)
                security.removePrice(p);
        }

        int removed = before - security.getPrices().size();
        loaded.client().markDirty();
        SaveResult saved = PortfolioFileService.saveModified(loaded, parsed, ctx);

        if (ctx.isJson())
        {
            JsonObject out = new JsonObject();
            out.addProperty("securityUuid", security.getUUID());
            out.addProperty("removedCount", removed);
            out.addProperty("remainingPrices", security.getPrices().size());
            out.add("saved", JsonSerializer.saveResult(saved));
            ctx.printJson(out);
        }
        else
        {
            ctx.printLine("Removed " + removed + " price(s) from '" + security.getName() + "' (remaining: "
                            + security.getPrices().size() + ") -> " + saved.path());
        }

        return CliException.EXIT_OK;
    }

    private static List<SecurityPrice> parsePriceFile(Path inputPath, String delimiterOpt)
    {
        String name = inputPath.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".json"))
            return parseJsonPrices(inputPath);
        return parseCsvPrices(inputPath, delimiterOpt);
    }

    private static List<SecurityPrice> parseJsonPrices(Path inputPath)
    {
        try
        {
            String content = Files.readString(inputPath, StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(content);
            JsonArray arr;
            if (root.isJsonArray())
            {
                arr = root.getAsJsonArray();
            }
            else if (root.isJsonObject() && root.getAsJsonObject().has("items")
                            && root.getAsJsonObject().get("items").isJsonArray())
            {
                arr = root.getAsJsonObject().getAsJsonArray("items");
            }
            else
            {
                throw CliException.validation("JSON price input must be an array or an object with an 'items' array");
            }

            List<SecurityPrice> result = new ArrayList<>();
            for (int i = 0; i < arr.size(); i++)
            {
                if (!arr.get(i).isJsonObject())
                    throw CliException.validation("Price entry at index " + i + " must be a JSON object");
                JsonObject obj = arr.get(i).getAsJsonObject();
                if (!obj.has("date") || !obj.has("value"))
                    throw CliException.validation("Price entry at index " + i + " requires 'date' and 'value'");
                LocalDate date = ValueParser.parseDate("items[" + i + "].date", obj.get("date").getAsString());
                long value = ValueParser.parseQuote("items[" + i + "].value", obj.get("value").getAsString(), false);
                result.add(new SecurityPrice(date, value));
            }
            return result;
        }
        catch (JsonSyntaxException e)
        {
            throw CliException.validation("Invalid JSON in '" + inputPath + "': " + e.getMessage());
        }
        catch (IOException e)
        {
            throw CliException.io("Failed to read price file '" + inputPath + "': " + e.getMessage(), e);
        }
    }

    private static List<SecurityPrice> parseCsvPrices(Path inputPath, String delimiterOpt)
    {
        try
        {
            List<String> lines = Files.readAllLines(inputPath, StandardCharsets.UTF_8);
            if (lines.isEmpty())
                return List.of();

            char delimiter;
            if (delimiterOpt != null)
            {
                if (delimiterOpt.length() != 1)
                    throw CliException.usage("--delimiter must be a single character");
                delimiter = delimiterOpt.charAt(0);
            }
            else
            {
                String firstLine = lines.get(0);
                delimiter = firstLine.indexOf(';') >= 0 && firstLine.indexOf(',') < 0 ? ';' : ',';
            }

            CSVFormat format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter).setTrim(true)
                            .setIgnoreEmptyLines(true).get();

            List<SecurityPrice> result = new ArrayList<>();
            try (Reader reader = Files.newBufferedReader(inputPath, StandardCharsets.UTF_8);
                            CSVParser parser = format.parse(reader))
            {
                int rowNum = 0;
                for (CSVRecord record : parser)
                {
                    rowNum++;
                    if (record.size() < 2)
                    {
                        throw CliException.validation("CSV line " + rowNum
                                        + " must contain at least 2 columns (date, value)");
                    }

                    String c0 = record.get(0).trim();
                    String c1 = record.get(1).trim();

                    // Skip header row if first column is not an ISO date
                    if (rowNum == 1 && !looksLikeIsoDate(c0))
                        continue;

                    LocalDate date = ValueParser.parseDate("line " + rowNum + " date", c0);
                    long value = ValueParser.parseQuote("line " + rowNum + " value", c1, false);
                    result.add(new SecurityPrice(date, value));
                }
            }
            return result;
        }
        catch (IOException e)
        {
            throw CliException.io("Failed to read CSV price file '" + inputPath + "': " + e.getMessage(), e);
        }
    }

    private static boolean looksLikeIsoDate(String value)
    {
        return value.length() == 10 && value.charAt(4) == '-' && value.charAt(7) == '-'
                        && Character.isDigit(value.charAt(0));
    }
}
