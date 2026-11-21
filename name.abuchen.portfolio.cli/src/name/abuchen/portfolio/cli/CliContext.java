package name.abuchen.portfolio.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.google.gson.JsonElement;

/**
 * Execution context passed to CLI commands: stdio streams, global flags,
 * environment access, and password sourcing.
 */
@SuppressWarnings("nls")
public final class CliContext
{
    @FunctionalInterface
    public interface PasswordPrompter
    {
        char[] prompt(String message);
    }

    public record PasswordSource(String literal, String envVar, String filePath, boolean fromStdin)
    {
        public static final PasswordSource NONE = new PasswordSource(null, null, null, false);

        public boolean isConfigured()
        {
            return literal != null || envVar != null || filePath != null || fromStdin;
        }
    }

    private final PrintStream out;
    private final PrintStream err;
    private final InputStream in;
    private final Function<String, String> env;
    private final PasswordPrompter prompter;
    private final boolean json;
    private final boolean compact;
    private final boolean verbose;
    private final PasswordSource passwordSource;
    private final OutputFormatter formatter;
    private char[] cachedStdinPassword;
    private boolean stdinPasswordRead;

    public CliContext(PrintStream out, PrintStream err, InputStream in, Function<String, String> env,
                    PasswordPrompter prompter, boolean json, boolean compact, boolean verbose,
                    PasswordSource passwordSource)
    {
        this.out = out;
        this.err = err;
        this.in = in;
        this.env = env;
        this.prompter = prompter;
        this.json = json || compact;
        this.compact = compact;
        this.verbose = verbose;
        this.passwordSource = passwordSource != null ? passwordSource : PasswordSource.NONE;
        this.formatter = new OutputFormatter(compact);
    }

    public PrintStream out()
    {
        return out;
    }

    public PrintStream err()
    {
        return err;
    }

    public boolean isJson()
    {
        return json;
    }

    public boolean isCompact()
    {
        return compact;
    }

    public boolean isVerbose()
    {
        return verbose;
    }

    public PasswordSource passwordSource()
    {
        return passwordSource;
    }

    public void printJson(JsonElement element)
    {
        out.println(formatter.toJson(element));
    }

    public void printTable(List<String> headers, List<List<String>> rows)
    {
        out.print(formatter.formatTable(headers, rows));
    }

    public void printKeyValues(Map<String, String> entries)
    {
        out.print(formatter.formatKeyValues(entries));
    }

    public void printLine(String line)
    {
        out.println(line);
    }

    public void logVerbose(String message)
    {
        if (verbose)
            err.println("[verbose] " + message);
    }

    /**
     * Resolves a password from the given {@link PasswordSource}. Returns a
     * newly allocated {@code char[]} that the caller should zero after use, or
     * {@code null} if no source was configured.
     */
    public char[] resolvePassword(PasswordSource source, boolean allowInteractivePrompt, String promptMessage)
    {
        int count = 0;
        if (source.literal() != null)
            count++;
        if (source.envVar() != null)
            count++;
        if (source.filePath() != null)
            count++;
        if (source.fromStdin())
            count++;

        if (count > 1)
        {
            throw CliException.usage(
                            "Specify only one password source (--password, --password-env, --password-file, or --password-stdin)");
        }

        if (source.literal() != null)
            return source.literal().toCharArray();

        if (source.envVar() != null)
        {
            String value = env.apply(source.envVar());
            if (value == null)
                throw CliException.passwordRequired(
                                "Environment variable '" + source.envVar() + "' is not set");
            return value.toCharArray();
        }

        if (source.filePath() != null)
        {
            Path path = Path.of(source.filePath());
            if (!Files.isRegularFile(path))
                throw CliException.io("Password file not found: " + path);
            try
            {
                String content = Files.readString(path, StandardCharsets.UTF_8);
                String firstLine = stripLineEnding(content);
                return firstLine.toCharArray();
            }
            catch (IOException e)
            {
                throw CliException.io("Failed to read password file '" + path + "': " + e.getMessage(), e);
            }
        }

        if (source.fromStdin())
        {
            if (!stdinPasswordRead)
            {
                stdinPasswordRead = true;
                try
                {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                    String line = reader.readLine();
                    if (line == null)
                        throw CliException.passwordRequired("No password received on standard input");
                    cachedStdinPassword = line.toCharArray();
                }
                catch (IOException e)
                {
                    throw CliException.io("Failed to read password from standard input: " + e.getMessage(), e);
                }
            }
            return Arrays.copyOf(cachedStdinPassword, cachedStdinPassword.length);
        }

        if (allowInteractivePrompt && prompter != null)
        {
            char[] prompted = prompter.prompt(promptMessage);
            if (prompted != null)
                return prompted;
        }

        return null;
    }

    public void clearSensitiveData()
    {
        if (cachedStdinPassword != null)
        {
            Arrays.fill(cachedStdinPassword, '\0');
            cachedStdinPassword = null;
        }
    }

    private static String stripLineEnding(String content)
    {
        int newline = content.indexOf('\n');
        String line = newline >= 0 ? content.substring(0, newline) : content;
        if (line.endsWith("\r"))
            line = line.substring(0, line.length() - 1);
        return line;
    }
}
