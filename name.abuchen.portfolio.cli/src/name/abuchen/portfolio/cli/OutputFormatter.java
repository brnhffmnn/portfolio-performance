package name.abuchen.portfolio.cli;

import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;

/**
 * Formats CLI outputs as either deterministic JSON (pretty or compact) or
 * clean, column-aligned plain text tables and key-value summaries.
 */
@SuppressWarnings("nls")
public final class OutputFormatter
{
    private final Gson gson;

    public OutputFormatter(boolean compact)
    {
        GsonBuilder builder = new GsonBuilder().disableHtmlEscaping();
        if (!compact)
            builder.setPrettyPrinting();
        this.gson = builder.create();
    }

    public String toJson(JsonElement element)
    {
        return gson.toJson(element);
    }

    public String formatKeyValues(Map<String, String> entries)
    {
        if (entries.isEmpty())
            return "";

        int maxKey = 0;
        for (String key : entries.keySet())
            maxKey = Math.max(maxKey, key.length());

        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : entries.entrySet())
        {
            sb.append(padRight(entry.getKey() + ":", maxKey + 2));
            sb.append(entry.getValue() != null ? entry.getValue() : "");
            sb.append(System.lineSeparator());
        }
        return sb.toString();
    }

    public String formatTable(List<String> headers, List<List<String>> rows)
    {
        int cols = headers.size();
        int[] widths = new int[cols];
        for (int c = 0; c < cols; c++)
            widths[c] = headers.get(c).length();

        for (List<String> row : rows)
        {
            for (int c = 0; c < cols && c < row.size(); c++)
            {
                String cell = safeCell(row.get(c));
                widths[c] = Math.max(widths[c], cell.length());
            }
        }

        StringBuilder sb = new StringBuilder();
        appendRow(sb, headers, widths);
        for (int c = 0; c < cols; c++)
        {
            if (c > 0)
                sb.append("  ");
            sb.append("-".repeat(widths[c]));
        }
        sb.append(System.lineSeparator());

        for (List<String> row : rows)
            appendRow(sb, row, widths);

        return sb.toString();
    }

    private static void appendRow(StringBuilder sb, List<String> row, int[] widths)
    {
        for (int c = 0; c < widths.length; c++)
        {
            String cell = c < row.size() ? safeCell(row.get(c)) : "";
            if (c > 0)
                sb.append("  ");
            if (c < widths.length - 1)
                sb.append(padRight(cell, widths[c]));
            else
                sb.append(cell);
        }
        sb.append(System.lineSeparator());
    }

    private static String safeCell(String value)
    {
        if (value == null)
            return "";
        return value.replace('\r', ' ').replace('\n', ' ');
    }

    private static String padRight(String value, int width)
    {
        if (value.length() >= width)
            return value;
        return value + " ".repeat(width - value.length());
    }
}
