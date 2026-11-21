package name.abuchen.portfolio.cli.commands;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonObject;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.FileFormat;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.SaveResult;
import name.abuchen.portfolio.cli.ValueParser;
import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;

@SuppressWarnings("nls")
public final class InitCommand implements Command
{
    @Override
    public String name()
    {
        return "init";
    }

    @Override
    public String summary()
    {
        return "Create a new empty portfolio file (XML or binary)";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli init <file> [options]

                        Creates a new portfolio file in XML or binary format.

                        Options:
                          --base-currency <CUR>     Base reporting currency (default: EUR)
                          -f, --format <fmt>        Target format: xml, xml-id, xml-zip, xml-aes256,
                                                    xml-aes128, binary, binary-aes256
                                                    (inferred from file extension if omitted)
                          --account <name>          Also create an initial cash account
                          --portfolio <name>        Also create an initial securities portfolio
                          --force                   Overwrite target file if it already exists
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("base-currency")
                        .option("format", "f")
                        .option("account")
                        .option("portfolio")
                        .flag("force")
                        .parse(args);

        Path target = Path.of(parsed.requirePositional(0, "file")).toAbsolutePath().normalize();
        parsed.rejectExtraPositionals(1);

        boolean force = parsed.has("force");
        if (Files.exists(target) && !force)
            throw CliException.conflict("Target file already exists: " + target + " (pass --force to overwrite)");

        String baseCurrency = ValueParser.parseCurrency("base-currency",
                        parsed.getOrDefault("base-currency", "EUR"));

        boolean hasPasswordConfigured = ctx.passwordSource().isConfigured();
        FileFormat format = parsed.has("format")
                        ? FileFormat.parse(parsed.get("format"))
                        : FileFormat.inferFromPath(target, hasPasswordConfigured);

        char[] password = null;
        try
        {
            if (format.isEncrypted())
            {
                password = ctx.resolvePassword(ctx.passwordSource(), true,
                                "Password for new file " + target.getFileName() + ": ");
                if (password == null || password.length == 0)
                {
                    throw CliException.passwordRequired("Encrypted format '" + format.getCliName()
                                    + "' requires --password, --password-env, --password-file, or --password-stdin.");
                }
            }

            Client client = new Client();
            client.setBaseCurrency(baseCurrency);

            Account initialAccount = null;
            if (parsed.has("account"))
            {
                String accountName = parsed.get("account").trim();
                if (accountName.isEmpty())
                    throw CliException.validation("Account name must not be empty");
                initialAccount = new Account(accountName);
                initialAccount.setCurrencyCode(baseCurrency);
                client.addAccount(initialAccount);
            }

            Portfolio initialPortfolio = null;
            if (parsed.has("portfolio"))
            {
                String portfolioName = parsed.get("portfolio").trim();
                if (portfolioName.isEmpty())
                    throw CliException.validation("Portfolio name must not be empty");
                initialPortfolio = new Portfolio(portfolioName);
                if (initialAccount != null)
                    initialPortfolio.setReferenceAccount(initialAccount);
                client.addPortfolio(initialPortfolio);
            }

            SaveResult result = PortfolioFileService.saveNew(client, target, format, password, force, ctx);

            if (ctx.isJson())
            {
                JsonObject json = JsonSerializer.saveResult(result);
                json.addProperty("baseCurrency", baseCurrency);
                if (initialAccount != null)
                    json.add("account", JsonSerializer.account(initialAccount, null));
                if (initialPortfolio != null)
                    json.add("portfolio", JsonSerializer.portfolio(initialPortfolio));
                ctx.printJson(json);
            }
            else
            {
                Map<String, String> summary = new LinkedHashMap<>();
                summary.put("File", result.path().toString());
                summary.put("Format", result.format().getCliName());
                summary.put("Base Currency", baseCurrency);
                if (initialAccount != null)
                    summary.put("Account", initialAccount.getName() + " (" + initialAccount.getUUID() + ")");
                if (initialPortfolio != null)
                    summary.put("Portfolio", initialPortfolio.getName() + " (" + initialPortfolio.getUUID() + ")");
                ctx.printKeyValues(summary);
            }

            return CliException.EXIT_OK;
        }
        finally
        {
            PortfolioFileService.zero(password);
        }
    }
}
