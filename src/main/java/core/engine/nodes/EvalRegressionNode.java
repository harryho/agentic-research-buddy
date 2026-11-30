package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.math3.distribution.TDistribution;
import org.apache.commons.math3.stat.regression.OLSMultipleLinearRegression;
import tech.tablesaw.api.DoubleColumn;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;

/**
 * Regression evaluation of a scored table. The `statistic` parameter selects the headline:
 * plain r2 (default), the adjusted r2 of the fit, or the coefficient p-values of a refit on
 * the feature columns - the numbers the ancestor studio's evaluation gates reported. An
 * optional `gate` (a comparison like ">0.50" or "<0.10") turns the node into a pass/fail
 * gate; a failed gate stops the node loudly instead of reporting a number it cannot vouch
 * for. The scored rows pass through unchanged so evaluations can chain.
 */
public final class EvalRegressionNode {

	private EvalRegressionNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("eval-regression", "evaluate",
				"R-squared, RMSE and MAE of a scored table, or its adjusted R-squared / coefficient p-values",
				List.of(new ParamSpec("actual", "string", "actual numeric column", true),
						new ParamSpec("predicted", "string", "predicted numeric column", true),
						new ParamSpec("statistic", "string",
								"headline statistic: r2 (default), adjusted-r2, or p-values", false),
						new ParamSpec("features", "string",
								"comma list of feature columns (needed by adjusted-r2 and p-values)", false),
						new ParamSpec("gate", "string",
								"pass/fail comparison for the headline, e.g. >0.50 or <0.10", false),
						new ParamSpec("out", "string", "metrics artifact file name", false)),
				1, 1, false);
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object upstream = ctx.soleInput();
			if (!(upstream instanceof Table table)) {
				throw new IllegalStateException("eval-regression node '" + node.id() + "' needs a table upstream");
			}
			String out = String.valueOf(node.params().getOrDefault("out", "metrics.csv"));
			String actual = String.valueOf(node.params().get("actual"));
			String predicted = String.valueOf(node.params().get("predicted"));
			String statistic = String.valueOf(node.params().getOrDefault("statistic", "r2"));
			double[] a = NodeData.vector(table, actual);
			double[] p = NodeData.vector(table, predicted);
			double mean = java.util.Arrays.stream(a).average().orElse(0);
			double ssTot = 0;
			double ssRes = 0;
			double absSum = 0;
			for (int i = 0; i < a.length; i++) {
				ssTot += (a[i] - mean) * (a[i] - mean);
				ssRes += (a[i] - p[i]) * (a[i] - p[i]);
				absSum += Math.abs(a[i] - p[i]);
			}
			double r2 = ssTot == 0 ? 1.0 : 1 - ssRes / ssTot;
			double rmse = Math.sqrt(ssRes / a.length);
			double mae = absSum / a.length;
			List<String> names = new ArrayList<>(List.of("r2", "rmse", "mae"));
			List<Double> values = new ArrayList<>(List.of(r2, rmse, mae));
			String gate = (String) node.params().get("gate");
			double headline = r2;
			double[] pValues = null;
			if (!"r2".equals(statistic)) {
				List<String> features = NodeData.features(
						String.valueOf(node.params().getOrDefault("features", "")));
				if (features.isEmpty()) {
					throw new IllegalStateException("eval-regression node '" + node.id()
							+ "' statistic '" + statistic + "' needs the features column list");
				}
				if ("adjusted-r2".equals(statistic)) {
					int n = a.length;
					int k = features.size();
					double adjusted = n - k - 1 <= 0 ? r2 : 1 - (1 - r2) * (n - 1.0) / (n - k - 1.0);
					names.add("adjusted_r2");
					values.add(adjusted);
					headline = adjusted;
				} else if ("p-values".equals(statistic)) {
					double[][] x = NodeData.matrix(table, features);
					OLSMultipleLinearRegression refit = new OLSMultipleLinearRegression();
					refit.newSampleData(a, x);
					double[] beta = refit.estimateRegressionParameters();
					double[] se = refit.estimateRegressionParametersStandardErrors();
					TDistribution dist = new TDistribution(a.length - beta.length);
					StringColumn termColumn = StringColumn.create("term");
					DoubleColumn estimateColumn = DoubleColumn.create("estimate");
					DoubleColumn stdErrorColumn = DoubleColumn.create("std_error");
					DoubleColumn tColumn = DoubleColumn.create("t_value");
					DoubleColumn pColumn = DoubleColumn.create("p_value");
					pValues = new double[beta.length];
					double maxP = 0;
					for (int i = 0; i < beta.length; i++) {
						double tValue = se[i] == 0 ? 0 : beta[i] / se[i];
						double pValue = 2 * dist.cumulativeProbability(-Math.abs(tValue));
						termColumn.append(i == 0 ? "intercept" : features.get(i - 1));
						estimateColumn.append(beta[i]);
						stdErrorColumn.append(se[i]);
						tColumn.append(tValue);
						pColumn.append(pValue);
						pValues[i] = pValue;
						maxP = Math.max(maxP, pValue);
					}
					Table.create(termColumn, estimateColumn, stdErrorColumn, tColumn, pColumn)
							.write().csv(ctx.workDir().resolve("pvalues.csv").toFile());
					names.add("max_p_value");
					values.add(maxP);
					headline = maxP;
				} else {
					throw new IllegalStateException("eval-regression node '" + node.id()
							+ "' has unknown statistic '" + statistic
							+ "' (expected r2, adjusted-r2 or p-values)");
				}
			}
			if (gate != null && !gate.isBlank()) {
				String comparison = gate.trim();
				boolean pass = true;
				if (pValues != null) {
					for (double pValue : pValues) {
						if (!compare(pValue, comparison)) {
							pass = false;
							break;
						}
					}
				} else {
					pass = compare(headline, comparison);
				}
				if (!pass) {
					throw new IllegalStateException("eval-regression node '" + node.id()
							+ "' gate " + comparison + " failed for " + statistic + " = " + headline);
				}
				names.add("gate_limit");
				values.add(parseBound(comparison));
				names.add("gate_pass");
				values.add(1.0);
			}
			StringColumn metricColumn = StringColumn.create("metric");
			DoubleColumn valueColumn = DoubleColumn.create("value");
			for (int i = 0; i < names.size(); i++) {
				metricColumn.append(names.get(i));
				valueColumn.append(values.get(i));
			}
			Table.create(metricColumn, valueColumn)
					.write().csv(ctx.workDir().resolve(out).toFile());
			// the scored rows pass through: evaluations annotate the run, they do not consume it
			return table;
		};
	}

	private static boolean compare(double value, String comparison) {
		String text = comparison.trim();
		double bound = parseBound(text);
		if (text.startsWith(">=")) {
			return value >= bound;
		}
		if (text.startsWith("<=")) {
			return value <= bound;
		}
		if (text.startsWith(">")) {
			return value > bound;
		}
		if (text.startsWith("<")) {
			return value < bound;
		}
		if (text.startsWith("!=")) {
			return Math.abs(value - bound) > 1e-12;
		}
		return Math.abs(value - bound) <= 1e-12;
	}

	private static double parseBound(String comparison) {
		String text = comparison.trim().replace(">=", "").replace("<=", "")
				.replace("!=", "").replace(">", "").replace("<", "").replace("=", "").trim();
		return Double.parseDouble(text);
	}
}
