package name.abuchen.portfolio.cli;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strict POSIX/GNU-style command-line argument parser supporting short options,
 * long options ({@code --key value} and {@code --key=value}), boolean flags,
 * repeatable options, and {@code --} end-of-options handling.
 */
@SuppressWarnings("nls")
public final class ArgParser
{
    public record OptionSpec(String canonicalName, String shortName, boolean takesValue, boolean repeatable)
    {
    }

    public static final class ParsedArgs
    {
        private final Map<String, List<String>> options;
        private final List<String> positionals;

        private ParsedArgs(Map<String, List<String>> options, List<String> positionals)
        {
            this.options = options;
            this.positionals = positionals;
        }

        public boolean has(String option)
        {
            return options.containsKey(option);
        }

        public String get(String option)
        {
            List<String> values = options.get(option);
            if (values == null || values.isEmpty())
                return null;
            return values.get(values.size() - 1);
        }

        public String getOrDefault(String option, String defaultValue)
        {
            String value = get(option);
            return value != null ? value : defaultValue;
        }

        public String require(String option)
        {
            String value = get(option);
            if (value == null)
                throw CliException.usage("Missing required option --" + option);
            return value;
        }

        public List<String> getAll(String option)
        {
            return options.getOrDefault(option, Collections.emptyList());
        }

        public List<String> positionals()
        {
            return Collections.unmodifiableList(positionals);
        }

        public String requirePositional(int index, String label)
        {
            if (index >= positionals.size())
                throw CliException.usage("Missing required argument: <" + label + ">");
            return positionals.get(index);
        }

        public void rejectExtraPositionals(int maxAllowed)
        {
            if (positionals.size() > maxAllowed)
                throw CliException.usage("Unexpected argument: " + positionals.get(maxAllowed));
        }
    }

    private final Map<String, OptionSpec> byLong = new LinkedHashMap<>();
    private final Map<String, OptionSpec> byShort = new LinkedHashMap<>();

    public ArgParser flag(String name)
    {
        return flag(name, null);
    }

    public ArgParser flag(String name, String shortName)
    {
        return register(new OptionSpec(name, shortName, false, false));
    }

    public ArgParser option(String name)
    {
        return option(name, null);
    }

    public ArgParser option(String name, String shortName)
    {
        return register(new OptionSpec(name, shortName, true, false));
    }

    public ArgParser repeatableOption(String name, String shortName)
    {
        return register(new OptionSpec(name, shortName, true, true));
    }

    /**
     * Registers standard write/save options shared by all mutation commands.
     */
    public ArgParser withSaveOptions()
    {
        option("output", "o");
        option("format", "f");
        flag("backup");
        option("new-password");
        option("new-password-env");
        option("new-password-file");
        return this;
    }

    private ArgParser register(OptionSpec spec)
    {
        byLong.put(spec.canonicalName(), spec);
        if (spec.shortName() != null)
            byShort.put(spec.shortName(), spec);
        return this;
    }

    public ParsedArgs parse(List<String> args)
    {
        Map<String, List<String>> values = new LinkedHashMap<>();
        List<String> positionals = new ArrayList<>();
        boolean endOfOptions = false;

        for (int i = 0; i < args.size(); i++)
        {
            String token = args.get(i);

            if (endOfOptions)
            {
                positionals.add(token);
                continue;
            }

            if ("--".equals(token))
            {
                endOfOptions = true;
                continue;
            }

            if (token.startsWith("--"))
            {
                int eq = token.indexOf('=');
                String name = eq >= 0 ? token.substring(2, eq) : token.substring(2);
                String inlineValue = eq >= 0 ? token.substring(eq + 1) : null;

                OptionSpec spec = byLong.get(name);
                if (spec == null)
                    throw CliException.usage("Unknown option: --" + name);

                if (spec.takesValue())
                {
                    String val = inlineValue;
                    if (val == null)
                    {
                        if (i + 1 >= args.size())
                            throw CliException.usage("Option --" + name + " requires a value");
                        val = args.get(++i);
                    }
                    recordValue(values, spec, val);
                }
                else
                {
                    if (inlineValue != null)
                        throw CliException.usage("Flag --" + name + " does not accept a value");
                    recordFlag(values, spec);
                }
            }
            else if (token.startsWith("-") && token.length() > 1 && !looksLikeNumber(token))
            {
                int eq = token.indexOf('=');
                String shortKey = eq >= 0 ? token.substring(1, eq) : token.substring(1);
                String inlineValue = eq >= 0 ? token.substring(eq + 1) : null;

                OptionSpec spec = byShort.get(shortKey);
                if (spec == null)
                    throw CliException.usage("Unknown option: -" + shortKey);

                if (spec.takesValue())
                {
                    String val = inlineValue;
                    if (val == null)
                    {
                        if (i + 1 >= args.size())
                            throw CliException.usage("Option -" + shortKey + " requires a value");
                        val = args.get(++i);
                    }
                    recordValue(values, spec, val);
                }
                else
                {
                    if (inlineValue != null)
                        throw CliException.usage("Flag -" + shortKey + " does not accept a value");
                    recordFlag(values, spec);
                }
            }
            else
            {
                positionals.add(token);
            }
        }

        return new ParsedArgs(values, positionals);
    }

    private static void recordFlag(Map<String, List<String>> values, OptionSpec spec)
    {
        values.computeIfAbsent(spec.canonicalName(), k -> new ArrayList<>()).add("true");
    }

    private static void recordValue(Map<String, List<String>> values, OptionSpec spec, String value)
    {
        List<String> list = values.computeIfAbsent(spec.canonicalName(), k -> new ArrayList<>());
        if (!spec.repeatable() && !list.isEmpty())
            throw CliException.usage("Option --" + spec.canonicalName() + " may only be specified once");
        list.add(value);
    }

    private static boolean looksLikeNumber(String token)
    {
        if (token.length() < 2 || token.charAt(0) != '-')
            return false;
        char c = token.charAt(1);
        return (c >= '0' && c <= '9') || c == '.';
    }
}
