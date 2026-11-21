package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonObject;

import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliContext.PasswordSource;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.FileFormat;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.PortfolioFileService.SaveResult;

@SuppressWarnings("nls")
public final class ConvertCommand implements Command
{
    @Override
    public String name()
    {
        return "convert";
    }

    @Override
    public String summary()
    {
        return "Convert a portfolio file between XML, binary, compressed, and encrypted formats";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli convert <input-file> <output-file> [options]

                        Converts a portfolio file between any supported formats (e.g. XML <-> binary,
                        XML <-> XML with ID references, plain <-> encrypted).

                        Options:
                          -f, --format <fmt>        Target format: xml, xml-id, xml-zip, xml-aes256,
                                                    xml-aes128, binary, binary-aes256
                                                    (inferred from output extension if omitted)
                          --new-password <pwd>      Password for encrypted target format
                          --new-password-env <var>  Read target password from environment variable
                          --new-password-file <f>   Read target password from file
                          --force                   Overwrite output file if it already exists
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser()
                        .option("format", "f")
                        .option("new-password")
                        .option("new-password-env")
                        .option("new-password-file")
                        .flag("force")
                        .parse(args);

        Path input = Path.of(parsed.requirePositional(0, "input-file"));
        Path output = Path.of(parsed.requirePositional(1, "output-file"));
        parsed.rejectExtraPositionals(2);

        LoadedPortfolio loaded = PortfolioFileService.load(input, ctx);

        PasswordSource newPasswordSource = PortfolioFileService.extractNewPasswordSource(parsed);
        boolean encryptByDefault = newPasswordSource.isConfigured();
        FileFormat targetFormat = parsed.has("format")
                        ? FileFormat.parse(parsed.get("format"))
                        : FileFormat.inferFromPath(output, encryptByDefault);

        SaveResult result = PortfolioFileService.convert(loaded, output, targetFormat, newPasswordSource,
                        parsed.has("force"), ctx);

        if (ctx.isJson())
        {
            JsonObject json = JsonSerializer.saveResult(result);
            json.addProperty("sourceFile", loaded.path().toString());
            json.addProperty("sourceFormat", loaded.format().getCliName());
            ctx.printJson(json);
        }
        else
        {
            Map<String, String> info = new LinkedHashMap<>();
            info.put("Source", loaded.path() + " [" + loaded.format().getCliName() + "]");
            info.put("Output", result.path() + " [" + result.format().getCliName() + "]");
            ctx.printKeyValues(info);
        }

        return CliException.EXIT_OK;
    }
}
