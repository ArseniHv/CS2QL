package io.github.arsenihv.cs2ql.core.sql;

import io.github.arsenihv.cs2ql.core.check.Type;
import io.github.arsenihv.cs2ql.core.plan.Plan.Param;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generated SQL. {@code text} is what users see, with numbered parameters ({@code $1}). It runs through JDBC as
 * {@link #executable()} with {@code ?}, binding {@link #executableParams()}, which repeats a value wherever its
 * number repeats. The result has one row per group (one row without {@code group by}) with the columns that
 * {@code output} describes.
 *
 * <p>{@code rows}, for a rate or an average, is the per-row query the statistics read: one row per included row,
 * ordered by series, with the measure, the group keys, the model columns ({@code model_*}) and the baseline
 * model's inputs ({@code bx1}, ...). It's null for a count, and in the per-row query itself.
 */
public record CompiledSql(String text, List<Param> params, Output output, CompiledSql rows) {

    private static final Pattern PARAM = Pattern.compile("\\$(\\d+)");

    /**
     * Result columns: the keys' columns, then {@code k} (rates), {@code n}, {@code mean} (averages), one count
     * column per exclusion reason, and {@code first_date}/{@code last_date} of the rows counted. In the per-row query,
     * {@code roleColumn} names the column holding the pov team's id (null without a pov role), so the evidence can
     * say which team a row counted.
     */
    public record Output(List<KeyColumns> keys, boolean hasK, boolean hasMean, List<Exclusion> exclusions,
                         String roleColumn) {

        public Output(List<KeyColumns> keys, boolean hasK, boolean hasMean, List<Exclusion> exclusions) {
            this(keys, hasK, hasMean, exclusions, null);
        }
    }

    /** A key's label and type, and the result columns holding it (two for a score: won, lost). */
    public record KeyColumns(String label, Type type, List<String> columns) {
    }

    /** An exclusion reason and the result column that counts it. */
    public record Exclusion(String reason, String column) {
    }

    public String executable() {
        return PARAM.matcher(text).replaceAll("?");
    }

    public List<Object> executableParams() {
        List<Object> out = new ArrayList<>();
        Matcher m = PARAM.matcher(text);
        while (m.find()) {
            out.add(params.get(Integer.parseInt(m.group(1)) - 1).value());
        }
        return out;
    }
}
