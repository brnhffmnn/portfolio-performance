package name.abuchen.portfolio.cli.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import name.abuchen.portfolio.checks.Checker;
import name.abuchen.portfolio.checks.Issue;
import name.abuchen.portfolio.cli.ArgParser;
import name.abuchen.portfolio.cli.CliContext;
import name.abuchen.portfolio.cli.CliException;
import name.abuchen.portfolio.cli.JsonSerializer;
import name.abuchen.portfolio.cli.PortfolioFileService;
import name.abuchen.portfolio.cli.PortfolioFileService.LoadedPortfolio;
import name.abuchen.portfolio.cli.ValueParser;

@SuppressWarnings("nls")
public final class ValidateCommand implements Command
{
    @Override
    public String name()
    {
        return "validate";
    }

    @Override
    public String summary()
    {
        return "Load a portfolio file and run built-in consistency checks";
    }

    @Override
    public String usage()
    {
        return """
                        Usage: portfolio-cli validate <file> [options]

                        Verifies that the portfolio file can be parsed and executes Portfolio
                        Performance's built-in consistency checks.

                        Options:
                          --strict                  Exit with code 1 if any consistency issues are found
                        """;
    }

    @Override
    public int execute(CliContext ctx, List<String> args)
    {
        var parsed = new ArgParser().flag("strict").parse(args);
        Path file = Path.of(parsed.requirePositional(0, "file"));
        parsed.rejectExtraPositionals(1);

        LoadedPortfolio loaded = PortfolioFileService.load(file, ctx);
        List<Issue> issues = Checker.runAll(loaded.client());

        if (ctx.isJson())
        {
            JsonObject json = new JsonObject();
            json.addProperty("file", loaded.path().toString());
            json.addProperty("format", loaded.format().getCliName());
            json.addProperty("valid", issues.isEmpty());
            json.addProperty("issueCount", issues.size());
            JsonArray arr = new JsonArray();
            for (Issue issue : issues)
                arr.add(JsonSerializer.issue(issue));
            json.add("issues", arr);
            ctx.printJson(json);
        }
        else
        {
            if (issues.isEmpty())
            {
                ctx.printLine("OK: " + loaded.path().getFileName() + " [" + loaded.format().getCliName()
                                + "] - 0 issues found.");
            }
            else
            {
                ctx.printLine("Found " + issues.size() + " issue(s) in " + loaded.path().getFileName() + ":");
                List<List<String>> rows = new ArrayList<>();
                for (Issue issue : issues)
                {
                    rows.add(List.of(
                                    issue.getDate() != null ? issue.getDate().toString() : "",
                                    issue.getEntity() != null ? issue.getEntity().toString() : "",
                                    issue.getAmount() != null ? ValueParser.formatAmount(issue.getAmount()) : "",
                                    issue.getLabel() != null ? issue.getLabel() : ""));
                }
                ctx.printTable(List.of("DATE", "ENTITY", "AMOUNT", "ISSUE"), rows);
            }
        }

        if (parsed.has("strict") && !issues.isEmpty())
            return CliException.EXIT_ERROR;

        return CliException.EXIT_OK;
    }
}
