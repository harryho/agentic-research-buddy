package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.util.List;
import java.util.Map;
import org.apache.commons.math3.linear.Array2DRowRealMatrix;
import org.apache.commons.math3.linear.ArrayRealVector;
import org.apache.commons.math3.stat.regression.OLSMultipleLinearRegression;
import tech.tablesaw.api.DoubleColumn;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;

public final class OlsNode {

	private OlsNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("ols-regression", "model",
				"ordinary least squares linear regression with a coefficient summary",
				List.of(new ParamSpec("target", "string", "numeric target column", true),
						new ParamSpec("features", "string", "comma list of numeric columns", true)),
				1, 1, false);
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object upstream = ctx.soleInput();
			if (!(upstream instanceof Table data)) {
				throw new IllegalStateException("ols-regression node '" + node.id() + "' needs a table upstream");
			}
			String target = String.valueOf(node.params().get("target"));
			List<String> features = NodeData.features(String.valueOf(node.params().get("features")));
			double[] y = NodeData.vector(data, target);
			double[][] x = NodeData.matrix(data, features);
			OLSMultipleLinearRegression ols = new OLSMultipleLinearRegression();
			ols.newSampleData(y, x);
			double[] beta = ols.estimateRegressionParameters();
			// the coefficient summary becomes a workspace artifact, not the node output
			StringColumn termColumn = StringColumn.create("term");
			tech.tablesaw.api.DoubleColumn coefficientColumn = tech.tablesaw.api.DoubleColumn.create("coefficient");
			String[] terms = new String[beta.length];
			terms[0] = "intercept";
			System.arraycopy(features.toArray(new String[0]), 0, terms, 1, features.size());
			for (int i = 0; i < beta.length; i++) {
				termColumn.append(terms[i]);
				coefficientColumn.append(beta[i]);
			}
			Table.create(termColumn, coefficientColumn)
					.write().csv(ctx.workDir().resolve("coefficients.csv").toFile());
			// the shared model-node output: the upstream rows pass through with fitted values
			double[] fitted = new double[x.length];
			for (int i = 0; i < x.length; i++) {
				double value = beta[0];
				for (int j = 0; j < x[i].length; j++) {
					value += beta[j + 1] * x[i][j];
				}
				fitted[i] = value;
			}
			// tablesaw tables are mutable: the upstream table is copied so the caller's
			// table object is never modified in place
			Table out = data.copy();
			out.addColumns(DoubleColumn.create("predicted", fitted));
			return out;
		};
	}
}
