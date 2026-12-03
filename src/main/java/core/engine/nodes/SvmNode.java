package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.util.List;
import smile.classification.SVM;
import tech.tablesaw.api.Table;

/** Support-vector-machine classification (Smile, Gaussian kernel): binary, or one-vs-one multi-class. */
public final class SvmNode {

	private SvmNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("svm-classify", "model", "support-vector-machine classification (binary or one-vs-one)",
				List.of(new ParamSpec("target", "string", "label column", true),
						new ParamSpec("features", "string", "comma list of numeric columns", true),
						new ParamSpec("c", "number", "regularization; default 1.0", false)),
				1, 1, false);
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object upstream = ctx.soleInput();
			if (!(upstream instanceof Table table)) {
				throw new IllegalStateException("svm-classify node '" + node.id() + "' needs a table upstream");
			}
			String target = String.valueOf(node.params().get("target"));
			List<String> features = NodeData.features(String.valueOf(node.params().get("features")));
			double c = Double.parseDouble(String.valueOf(node.params().getOrDefault("c", "1.0")));
			NodeData.Coded coded = NodeData.labels(table, target);
			double[][] x = NodeData.matrix(table, features);
			int[] predicted;
			if (coded.levels().size() == 2) {
				int[] y = new int[x.length];
				for (int i = 0; i < x.length; i++) {
					y[i] = coded.y()[i] == 0 ? -1 : 1;
				}
				smile.classification.Classifier<double[]> svm = SVM.fit(x, y, new SVM.Options(c));
				predicted = new int[x.length];
				for (int i = 0; i < x.length; i++) {
					predicted[i] = svm.predict(x[i]) <= 0 ? 0 : 1;
				}
			} else {
				// one-vs-one over the binary learner: a vote per pair, ties to the lowest level
				int levels = coded.levels().size();
				int[][] pairRows = new int[levels * (levels - 1) / 2][];
				smile.classification.Classifier<double[]>[] models =
						new smile.classification.Classifier[pairRows.length];
				int pair = 0;
				for (int a = 0; a < levels; a++) {
					for (int b = a + 1; b < levels; b++) {
						int count = 0;
						for (int i = 0; i < x.length; i++) {
							int code = coded.y()[i];
							if (code == a || code == b) {
								count++;
							}
						}
						double[][] subX = new double[count][];
						int[] subY = new int[count];
						int at = 0;
						for (int i = 0; i < x.length; i++) {
							int code = coded.y()[i];
							if (code == a || code == b) {
								subX[at] = x[i];
								subY[at] = code == a ? -1 : 1;
								at++;
							}
						}
						models[pair] = SVM.fit(subX, subY, new SVM.Options(c));
						pairRows[pair] = new int[] { a, b };
						pair++;
					}
				}
				int[] votes = new int[levels];
				predicted = new int[x.length];
				for (int i = 0; i < x.length; i++) {
					java.util.Arrays.fill(votes, 0);
					for (int p = 0; p < models.length; p++) {
						int signed = models[p].predict(x[i]);
						int winner = signed <= 0 ? pairRows[p][0] : pairRows[p][1];
						votes[winner]++;
					}
					int best = 0;
					for (int level = 1; level < levels; level++) {
						if (votes[level] > votes[best]) {
							best = level;
						}
					}
					predicted[i] = best;
				}
			}
			return NodeData.withPredicted(table, predicted, coded.levels());
		};
	}
}
