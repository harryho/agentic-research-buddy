package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import tech.tablesaw.api.DoubleColumn;
import tech.tablesaw.api.Table;

/**
 * Prepares a table for a model: the missing values of the kept columns are imputed (a
 * numeric column takes its median, a categorical column its most frequent value), the
 * categorical columns named for encoding become one indicator column per category, the
 * target and the feature columns are kept, and the rest are dropped - the modelling
 * frame the model node consumes.
 */
public final class PrepareNode {

	private PrepareNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("prepare", "data",
				"impute the missing values and select the modelling columns",
				List.of(new ParamSpec("target", "string", "the target column", true),
						new ParamSpec("features", "string", "comma list of the feature columns", true),
						new ParamSpec("encode", "string",
								"comma list of categorical columns to one-hot encode", false)),
				1, 1, true);
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object upstream = ctx.soleInput();
			if (!(upstream instanceof Table table)) {
				throw new IllegalStateException("prepare node '" + node.id() + "' needs a table upstream");
			}
			String target = String.valueOf(node.params().get("target"));
			List<String> features = NodeData.features(String.valueOf(node.params().get("features")));
			if (!table.columnNames().contains(target)) {
				throw new IllegalStateException("prepare node '" + node.id() + "' has no column '"
						+ target + "' in the table (columns: " + table.columnNames() + ")");
			}
			List<String> missing = new ArrayList<>();
			for (String feature : features) {
				if (!table.columnNames().contains(feature)) {
					missing.add(feature);
				}
			}
			if (!missing.isEmpty()) {
				throw new IllegalStateException("prepare node '" + node.id() + "' has no column(s) "
						+ String.join(", ", missing) + " in the table (columns: " + table.columnNames() + ")");
			}

			List<String> keep = new ArrayList<>();
			keep.add(target);
			keep.addAll(features);
			List<String> encode = NodeData.features(
					String.valueOf(node.params().getOrDefault("encode", "")));
			List<String> kept = new ArrayList<>(keep);
			for (String column : encode) {
				if (!table.columnNames().contains(column)) {
					throw new IllegalStateException("prepare node '" + node.id() + "' cannot encode '"
							+ column + "': the table has no such column (columns: "
							+ table.columnNames() + ")");
				}
				if (!kept.contains(column)) {
					kept.add(column);
				}
			}
			Table out = table.selectColumns(kept.toArray(String[]::new));
			for (String column : keep) {
				if (out.column(column) instanceof tech.tablesaw.api.NumericColumn) {
					imputeMedian(out, column);
				} else if (out.column(column) instanceof tech.tablesaw.api.StringColumn) {
					imputeMode(out, column);
				}
			}
			for (String column : encode) {
				if (out.column(column) instanceof tech.tablesaw.api.StringColumn) {
					imputeMode(out, column);
				}
			}
			oneHotEncode(out, encode);
			return out;
		};
	}

	/**
	 * One-hot encodes the named categorical columns: each category becomes an indicator
	 * column and the categorical column itself is dropped. Categories that differ only in
	 * case or surrounding blanks are one category - the first spelling seen names it - so
	 * a dataset that writes "Low Fat" and "low fat" does not split into two columns. The
	 * indicator names carry the category label with the blanks underscored, and a name
	 * already taken in the table gets a numeric suffix, so the encoding never collides.
	 */
	private static void oneHotEncode(Table table, List<String> columns) {
		for (String column : columns) {
			if (!(table.column(column) instanceof tech.tablesaw.api.StringColumn)) {
				continue;
			}
			tech.tablesaw.api.StringColumn values = table.stringColumn(column);
			java.util.LinkedHashMap<String, String> categories = new java.util.LinkedHashMap<>();
			for (int i = 0; i < values.size(); i++) {
				String value = values.get(i);
				String key = categoryKey(value);
				categories.putIfAbsent(key, key.isEmpty() ? "" : value.trim());
			}
			for (java.util.Map.Entry<String, String> category : categories.entrySet()) {
				String name = uniqueName(table, column + "_" + token(category.getValue()));
				DoubleColumn indicator = DoubleColumn.create(name);
				for (int i = 0; i < values.size(); i++) {
					indicator.append(categoryKey(values.get(i)).equals(category.getKey())
							? 1.0 : 0.0);
				}
				table.addColumns(indicator);
			}
			table.removeColumns(column);
		}
	}

	/** The category key: the value trimmed and case-folded. */
	private static String categoryKey(String value) {
		return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
	}

	/** The label as a column-name fragment: the blanks underscored, the rest kept. */
	private static String token(String label) {
		String fragment = label.trim().replaceAll("[^A-Za-z0-9]+", "_")
				.replaceAll("(^_)|(_$)", "");
		return fragment.isEmpty() ? "value" : fragment;
	}

	/** A column name no other column of the table holds yet, whatever its casing. */
	private static String uniqueName(Table table, String candidate) {
		String name = candidate;
		int suffix = 2;
		while (holdsName(table, name)) {
			name = candidate + "_" + suffix;
			suffix++;
		}
		return name;
	}

	private static boolean holdsName(Table table, String name) {
		for (String existing : table.columnNames()) {
			if (existing.equalsIgnoreCase(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Fills the gaps of a numeric column with its median. A column that is not already a
	 * double becomes one - the modelling frame reads numbers, not integers.
	 */
	private static void imputeMedian(Table table, String column) {
		tech.tablesaw.api.NumericColumn<?> numeric = table.numberColumn(column);
		int size = numeric.size();
		double[] values = new double[size];
		boolean[] missing = new boolean[size];
		int present = 0;
		for (int i = 0; i < size; i++) {
			missing[i] = numeric.isMissing(i);
			values[i] = missing[i] ? Double.NaN : numeric.getDouble(i);
			if (!missing[i]) {
				present++;
			}
		}
		if (present == size) {
			return;
		}
		double[] known = new double[present];
		int at = 0;
		for (int i = 0; i < size; i++) {
			if (!missing[i]) {
				known[at++] = values[i];
			}
		}
		java.util.Arrays.sort(known);
		double median = known.length % 2 == 1 ? known[known.length / 2]
				: (known[known.length / 2 - 1] + known[known.length / 2]) / 2.0;
		for (int i = 0; i < size; i++) {
			if (missing[i]) {
				values[i] = median;
			}
		}
		if (numeric instanceof DoubleColumn doubles) {
			for (int i = 0; i < size; i++) {
				doubles.set(i, values[i]);
			}
		} else {
			table.replaceColumn(column, DoubleColumn.create(column, values));
		}
	}

	/** Fills the gaps of a categorical column with its most frequent value. */
	private static void imputeMode(Table table, String column) {
		tech.tablesaw.api.StringColumn values = table.stringColumn(column).copy();
		java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
		int missing = 0;
		for (int i = 0; i < values.size(); i++) {
			String value = values.get(i);
			if (value == null || value.isEmpty()) {
				missing++;
			} else {
				counts.merge(value, 1, Integer::sum);
			}
		}
		if (missing == 0) {
			return;
		}
		String mode = counts.entrySet().stream()
				.max(Comparator.<java.util.Map.Entry<String, Integer>>comparingInt(
						java.util.Map.Entry::getValue).thenComparing(java.util.Map.Entry::getKey))
				.map(java.util.Map.Entry::getKey).orElse("");
		for (int i = 0; i < values.size(); i++) {
			String value = values.get(i);
			if (value == null || value.isEmpty()) {
				values.set(i, mode);
			}
		}
		table.replaceColumn(column, values);
	}
}
