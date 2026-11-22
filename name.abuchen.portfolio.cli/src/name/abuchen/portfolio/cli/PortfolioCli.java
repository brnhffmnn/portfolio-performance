package name.abuchen.portfolio.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;

import com.google.gson.JsonObject;

import name.abuchen.portfolio.PortfolioLog;
import name.abuchen.portfolio.cli.CliContext.PasswordPrompter;
import name.abuchen.portfolio.cli.CliContext.PasswordSource;
import name.abuchen.portfolio.cli.commands.AccountsCommand;
import name.abuchen.portfolio.cli.commands.Command;
import name.abuchen.portfolio.cli.commands.ConvertCommand;
import name.abuchen.portfolio.cli.commands.ExportCommand;
import name.abuchen.portfolio.cli.commands.HoldingsCommand;
import name.abuchen.portfolio.cli.commands.InfoCommand;
import name.abuchen.portfolio.cli.commands.InitCommand;
import name.abuchen.portfolio.cli.commands.PerformanceCommand;
import name.abuchen.portfolio.cli.commands.PortfoliosCommand;
import name.abuchen.portfolio.cli.commands.PricesCommand;
import name.abuchen.portfolio.cli.commands.SecuritiesCommand;
import name.abuchen.portfolio.cli.commands.TradesCommand;
import name.abuchen.portfolio.cli.commands.TransactionsCommand;
import name.abuchen.portfolio.cli.commands.ValidateCommand;
import name.abuchen.portfolio.cli.commands.WatchlistsCommand;
import name.abuchen.portfolio.model.Client;

/**
 * Headless CLI command dispatcher and runtime. Designed to be invoked both from
 * {@link PortfolioCliMain} and directly in unit tests with injected streams and
 * environment.
 */
@SuppressWarnings("nls")
public final class PortfolioCli
{
    public static final String PROGRAM_NAME = "portfolio-cli";

    private final PrintStream out;
    private final PrintStream err;
    private final InputStream in;
    private final Function<String, String> env;
    private final PasswordPrompter prompter;
    private final Map<String, Command> commands = new LinkedHashMap<>();

    public PortfolioCli(PrintStream out, PrintStream err, InputStream in, Function<String, String> env,
                    PasswordPrompter prompter)
    {
        this.out = out;
        this.err = err;
        this.in = in;
        this.env = env;
        this.prompter = prompter;

        register(new InitCommand());
        register(new InfoCommand());
        register(new ConvertCommand());
        register(new ValidateCommand());
        register(new AccountsCommand());
        register(new PortfoliosCommand());
        register(new SecuritiesCommand());
        register(new WatchlistsCommand());
        register(new PricesCommand());
        register(new TransactionsCommand());
        register(new HoldingsCommand());
        register(new PerformanceCommand());
        register(new TradesCommand());
        register(new ExportCommand());
    }

    private void register(Command command)
    {
        commands.put(command.name(), command);
    }

    public int run(String... args)
    {
        return run(List.of(args));
    }

    public int run(List<String> rawArgs)
    {
        boolean json = false;
        boolean compact = false;
        boolean verbose = false;
        boolean help = false;
        boolean version = false;
        String password = null;
        String passwordEnv = null;
        String passwordFile = null;
        boolean passwordStdin = false;

        List<String> remaining = new ArrayList<>();
        boolean afterDoubleDash = false;

        try
        {
            for (int i = 0; i < rawArgs.size(); i++)
            {
                String token = rawArgs.get(i);
                if (afterDoubleDash)
                {
                    remaining.add(token);
                    continue;
                }

                if ("--".equals(token))
                {
                    afterDoubleDash = true;
                    remaining.add(token);
                    continue;
                }

                if ("--json".equals(token))
                {
                    json = true;
                }
                else if ("--compact".equals(token))
                {
                    json = true;
                    compact = true;
                }
                else if ("-v".equals(token) || "--verbose".equals(token))
                {
                    verbose = true;
                }
                else if ("-h".equals(token) || "--help".equals(token))
                {
                    help = true;
                }
                else if ("-V".equals(token) || "--version".equals(token))
                {
                    version = true;
                }
                else if ("--password-stdin".equals(token))
                {
                    passwordStdin = true;
                }
                else if ("-p".equals(token) || "--password".equals(token))
                {
                    password = nextArgValue(rawArgs, i, token);
                    i++;
                }
                else if (token.startsWith("--password="))
                {
                    password = token.substring("--password=".length());
                }
                else if (token.startsWith("-p="))
                {
                    password = token.substring("-p=".length());
                }
                else if ("--password-env".equals(token))
                {
                    passwordEnv = nextArgValue(rawArgs, i, token);
                    i++;
                }
                else if (token.startsWith("--password-env="))
                {
                    passwordEnv = token.substring("--password-env=".length());
                }
                else if ("--password-file".equals(token))
                {
                    passwordFile = nextArgValue(rawArgs, i, token);
                    i++;
                }
                else if (token.startsWith("--password-file="))
                {
                    passwordFile = token.substring("--password-file=".length());
                }
                else
                {
                    remaining.add(token);
                }
            }

            PasswordSource passwordSource = new PasswordSource(password, passwordEnv, passwordFile, passwordStdin);
            CliContext ctx = new CliContext(out, err, in, env, prompter, json, compact, verbose, passwordSource);

            final boolean logVerbose = verbose;
            PortfolioLog.setFallbackLogger(status -> {
                if (logVerbose)
                    err.println("[log] " + status.getMessage());
            });

            try
            {
                if (version)
                {
                    printVersion(ctx);
                    return CliException.EXIT_OK;
                }

                if (remaining.isEmpty())
                {
                    printGlobalHelp();
                    return CliException.EXIT_OK;
                }

                String cmdName = remaining.get(0);
                List<String> cmdArgs = remaining.subList(1, remaining.size());

                if ("help".equals(cmdName))
                {
                    if (cmdArgs.isEmpty())
                    {
                        printGlobalHelp();
                        return CliException.EXIT_OK;
                    }
                    Command target = commands.get(cmdArgs.get(0));
                    if (target == null)
                        throw CliException.usage("Unknown command: " + cmdArgs.get(0));
                    out.print(target.usage());
                    return CliException.EXIT_OK;
                }

                Command command = commands.get(cmdName);
                if (command == null)
                {
                    if (help)
                    {
                        printGlobalHelp();
                        return CliException.EXIT_OK;
                    }
                    throw CliException.usage("Unknown command: '" + cmdName + "'. Run '" + PROGRAM_NAME
                                    + " --help' for usage.");
                }

                if (help)
                {
                    out.print(command.usage());
                    return CliException.EXIT_OK;
                }

                return command.execute(ctx, cmdArgs);
            }
            finally
            {
                ctx.clearSensitiveData();
                PortfolioLog.setFallbackLogger(null);
            }
        }
        catch (CliException e)
        {
            reportError(json, compact, verbose, e);
            return e.getExitCode();
        }
        catch (RuntimeException e)
        {
            CliException wrapped = new CliException(CliException.EXIT_ERROR, "internal-error",
                            e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(), e);
            reportError(json, compact, verbose, wrapped);
            return wrapped.getExitCode();
        }
    }

    private void reportError(boolean json, boolean compact, boolean verbose, CliException ex)
    {
        if (json)
        {
            err.println(new OutputFormatter(compact).toJson(JsonSerializer.error(ex)));
        }
        else
        {
            err.println("Error: " + ex.getMessage());
        }

        if (verbose && ex.getCause() != null)
            ex.getCause().printStackTrace(err);
    }

    private void printVersion(CliContext ctx)
    {
        String version = readCliVersion();
        String javaVersion = System.getProperty("java.version", "unknown");
        if (ctx.isJson())
        {
            JsonObject obj = new JsonObject();
            obj.addProperty("program", PROGRAM_NAME);
            obj.addProperty("version", version);
            obj.addProperty("portfolioModelVersion", Client.CURRENT_VERSION);
            obj.addProperty("javaVersion", javaVersion);
            ctx.printJson(obj);
        }
        else
        {
            out.println(PROGRAM_NAME + " " + version + " (model v" + Client.CURRENT_VERSION + ", Java " + javaVersion
                            + ")");
        }
    }

    private void printGlobalHelp()
    {
        StringBuilder sb = new StringBuilder();
        sb.append("Portfolio Performance Headless CLI (").append(readCliVersion()).append(")").append('\n');
        sb.append("Read, inspect, analyze, convert, and modify Portfolio Performance files (XML & binary).")
                        .append('\n');
        sb.append('\n');
        sb.append("Usage: ").append(PROGRAM_NAME).append(" [global-options] <command> [subcommand] [options]")
                        .append('\n');
        sb.append('\n');
        sb.append("Global options:").append('\n');
        sb.append("  -h, --help                 Show help for the CLI or a specific command").append('\n');
        sb.append("  -V, --version              Print version information").append('\n');
        sb.append("  -v, --verbose              Enable diagnostic logging to stderr").append('\n');
        sb.append("      --json                 Output structured JSON").append('\n');
        sb.append("      --compact              Compact single-line JSON output (implies --json)").append('\n');
        sb.append("  -p, --password <pwd>       Password for encrypted portfolio files").append('\n');
        sb.append("      --password-env <var>   Read password from an environment variable").append('\n');
        sb.append("      --password-file <f>    Read password from the first line of a file").append('\n');
        sb.append("      --password-stdin       Read password from standard input").append('\n');
        sb.append('\n');
        sb.append("Commands:").append('\n');

        int width = commands.keySet().stream().mapToInt(String::length).max().orElse(12) + 2;
        for (Command cmd : commands.values())
        {
            sb.append("  ").append(cmd.name());
            sb.append(" ".repeat(Math.max(2, width - cmd.name().length())));
            sb.append(cmd.summary()).append('\n');
        }

        sb.append('\n');
        sb.append("Supported file formats: ").append(FileFormat.supportedNames()).append('\n');
        sb.append("Run '").append(PROGRAM_NAME).append(" help <command>' or '").append(PROGRAM_NAME)
                        .append(" <command> --help' for command details.").append('\n');
        out.print(sb);
    }

    private static String nextArgValue(List<String> args, int index, String flag)
    {
        if (index + 1 >= args.size())
            throw CliException.usage("Option " + flag + " requires a value");
        return args.get(index + 1);
    }

    public static String readCliVersion()
    {
        try (InputStream stream = PortfolioCli.class.getResourceAsStream("/cli-version.properties"))
        {
            if (stream != null)
            {
                Properties props = new Properties();
                props.load(stream);
                String v = props.getProperty("cli.version");
                if (v != null && !v.isBlank() && !v.startsWith("${"))
                    return v.trim();
            }
        }
        catch (IOException ignore)
        {
            // fall through to package version
        }

        Package pkg = PortfolioCli.class.getPackage();
        if (pkg != null && pkg.getImplementationVersion() != null)
            return pkg.getImplementationVersion();

        return "0.90.1-SNAPSHOT";
    }
}
