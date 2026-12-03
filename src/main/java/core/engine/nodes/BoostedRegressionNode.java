package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import tech.tablesaw.api.DoubleColumn;
import tech.tablesaw.api.Table;

/**
 * Gradient-boosted regression: each round fits a stump on the residuals and adds a
 * learning-rate share of it to the prediction. The fit is deterministic - every random
 * choice comes from the run seed - because a seeded run must reproduce its outputs
 * exactly.
 */
public final class BoostedRegressionNode {

	private BoostedRegressionNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("boosted-regression", "model",
				"gradient-boosted regression stumps (seeded)",
				List.of(new ParamSpec("target", "string", "numeric target column", true),
						new ParamSpec("features", "string", "comma list of numeric columns", true),
						new ParamSpec("rounds", "number", "boosting rounds; default 100", false),
						new ParamSpec("eta", "number", "learning rate; default 0.1", false),
						new ParamSpec("seed", "number", "seed override; the run seed by default", false)),
				1, 1, true);
	}

	/** One stump: a feature, a threshold, and the value on each side. */
	record Stump(int feature, double threshold, double left, double right) {

		double predict(double[] row) {
			return row[feature] <= threshold ? left : right;
		}
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object upstream = ctx.soleInput();
			if (!(upstream instanceof Table table)) {
				throw new IllegalStateException(
						"boosted-regression node '" + node.id() + "' needs a table upstream");
			}
			String target = String.valueOf(node.params().get("target"));
			List<String> features = NodeData.features(String.valueOf(node.params().get("features")));
			int rounds = Integer.parseInt(String.valueOf(node.params().getOrDefault("rounds", "100")));
			double eta = Double.parseDouble(String.valueOf(node.params().getOrDefault("eta", "0.1")));
			long seed = Long.parseLong(String.valueOf(node.params().getOrDefault("seed",
					String.valueOf(ctx.seed()))));

			double[] y = NodeData.vector(table, target);
			double[][] x = NodeData.matrix(table, features);
			double[] prediction = new double[y.length];
			Random rng = new Random(seed);
			for (int round = 0; round < rounds; round++) {
				double[] residual = new double[y.length];
				for (int i = 0; i < y.length; i++) {
					residual[i] = y[i] - prediction[i];
				}
				Stump stump = fitStump(x, residual, rng);
				if (stump == null) {
					break;
				}
				for (int i = 0; i < y.length; i++) {
					prediction[i] += eta * stump.predict(x[i]);
				}
			}

			Table out = table.copy();
			DoubleColumn predicted = DoubleColumn.create("predicted");
			for (double value : prediction) {
				predicted.append(value);
			}
			out.addColumns(predicted);
			return out;
		};
	}

	/**
	 * The best stump for the residuals: the split with the largest reduction in the sum of
	 * squared errors. The feature order is shuffled per round from the run seed, so the
	 * choice among equal splits is deterministic but not positional.
	 */
	private static Stump fitStump(double[][] x, double[] residual, Random rng) {
		int features = x[0].length;
		List<Integer> order = new ArrayList<>();
		for (int f = 0; f < features; f++) {
			order.add(f);
		}
		java.util.Collections.shuffle(order, rng);
		double total = 0;
		for (double value : residual) {
			total += value;
		}
		double totalSquares = 0;
		for (double value : residual) {
			totalSquares += value * value;
		}
		Stump best = null;
		double bestGain = 0;
		for (int feature : order) {
			Integer[] rows = new Integer[x.length];
			for (int i = 0; i < rows.length; i++) {
				rows[i] = i;
			}
			java.util.Arrays.sort(rows, (a, b) -> Double.compare(x[a][feature], x[b][feature]));
			double leftSum = 0;
			double leftSquares = 0;
			int leftCount = 0;
			for (int i = 0; i < rows.length - 1; i++) {
				double value = residual[rows[i]];
				leftSum += value;
				leftSquares += value * value;
				leftCount++;
				if (x[rows[i]][feature] == x[rows[i + 1]][feature]) {
					continue;
				}
				int rightCount = rows.length - leftCount;
				double rightSum = total - leftSum;
				double rightSquares = totalSquares - leftSquares;
				// the between-group sum of squares the split buys: with the total fixed,
				// maximising it minimises the sum of squares left within the two sides
				double gain = leftSum * leftSum / leftCount + rightSum * rightSum / rightCount;
				if (gain > bestGain) {
					bestGain = gain;
					double threshold = (x[rows[i]][feature] + x[rows[i + 1]][feature]) / 2.0;
					double left = leftSum / leftCount;
					double right = rightCount == 0 ? left : rightSum / rightCount;
					best = new Stump(feature, threshold, left, right);
				}
			}
		}
		return best;
	}
}
