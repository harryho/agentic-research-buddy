package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import tech.tablesaw.api.DoubleColumn;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;

/**
 * The model explanation of a scored classification table: the confusion pairs, per-class
 * precision and recall, and - when feature columns are named - the misclassification
 * profile, each feature's mean among the wrong rows against its mean among the correct
 * ones. The explanation reads the scored rows, so it needs no handle on the trained model
 * and is deterministic by construction. The scored rows pass through.
 */
public final class ExplanationModelNode {

	private ExplanationModelNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("explanation-model", "explanation",
				"confusion, per-class precision/recall and the misclassification profile of a scored table",
				List.of(new ParamSpec("actual", "string", "actual label column", true),
						new ParamSpec("predicted", "string", "predicted label column", true),
						new ParamSpec("features", "string",
								"comma list of numeric columns to profile against the errors", false),
						new ParamSpec("out", "string", "explanation artifact file name", false)),
				1, 1, false);
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object upstream = ctx.soleInput();
			if (!(upstream instanceof Table table)) {
				throw new IllegalStateException("explanation-model node '" + node.id()
						+ "' needs a table upstream");
			}
			String actual = String.valueOf(node.params().get("actual"));
			String predicted = String.valueOf(node.params().get("predicted"));
			int total = table.rowCount();
			TreeSet<String> levels = new TreeSet<>();
			TreeSet<String> pairs = new TreeSet<>();
			for (int r = 0; r < total; r++) {
				levels.add(table.getString(r, actual));
				String a = table.getString(r, actual);
				String p = table.getString(r, predicted);
				if (!a.equals(p)) {
					pairs.add(a + ">" + p);
				}
			}
			StringColumn metricColumn = StringColumn.create("metric");
			DoubleColumn valueColumn = DoubleColumn.create("value");
			int hits = 0;
			for (int r = 0; r < total; r++) {
				if (table.getString(r, actual).equals(table.getString(r, predicted))) {
					hits++;
				}
			}
			metricColumn.append("accuracy");
			valueColumn.append((double) hits / total);
			for (String pair : pairs) {
				int count = 0;
				for (int r = 0; r < total; r++) {
					String a = table.getString(r, actual);
					String p = table.getString(r, predicted);
					if (!a.equals(p) && (a + ">" + p).equals(pair)) {
						count++;
					}
				}
				metricColumn.append("confusion:" + pair);
				valueColumn.append(count);
			}
			for (String level : levels) {
				int truth = 0;
				int called = 0;
				int caught = 0;
				for (int r = 0; r < total; r++) {
					boolean is = table.getString(r, actual).equals(level);
					boolean said = table.getString(r, predicted).equals(level);
					if (is) {
						truth++;
						if (said) {
							caught++;
						}
					}
					if (said) {
						called++;
					}
				}
				metricColumn.append("recall:" + level);
				valueColumn.append(truth == 0 ? 1.0 : (double) caught / truth);
				metricColumn.append("precision:" + level);
				valueColumn.append(called == 0 ? 1.0 : (double) caught / called);
			}
			List<String> features = NodeData.features(
					String.valueOf(node.params().getOrDefault("features", "")));
			for (String feature : features) {
				double wrongSum = 0;
				double rightSum = 0;
				int wrong = 0;
				for (int r = 0; r < total; r++) {
					double value = table.numberColumn(feature).getDouble(r);
					if (table.getString(r, actual).equals(table.getString(r, predicted))) {
						rightSum += value;
					} else {
						wrongSum += value;
						wrong++;
					}
				}
				metricColumn.append("profile:" + feature);
				valueColumn.append(wrong == 0 ? 0.0
						: wrongSum / wrong - rightSum / (total - wrong));
			}
			String out = String.valueOf(node.params().getOrDefault("out", "explanation.csv"));
			Table.create(metricColumn, valueColumn)
					.write().csv(ctx.workDir().resolve(out).toFile());
			// the scored rows pass through: explanations annotate the run, they do not consume it
			return table;
		};
	}
}
