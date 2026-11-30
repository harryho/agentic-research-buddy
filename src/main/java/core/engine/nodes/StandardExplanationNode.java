package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.util.List;
import org.apache.commons.math3.distribution.TDistribution;
import org.apache.commons.math3.stat.regression.OLSMultipleLinearRegression;
import tech.tablesaw.api.Table;

/**
 * The standard explanation of the ancestor studio, rendered as a workspace report: model
 * summary, coefficient table with p-values, and the significance statement per
 * coefficient. It consumes the scored rows and refits the declared equation, so the report
 * is computed from the data that actually flowed - nothing is copied from elsewhere.
 */
public final class StandardExplanationNode {

	private StandardExplanationNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("explanation-standard", "explanation",
				"standard regression report: model summary, coefficient table, significance statements",
				List.of(new ParamSpec("dependent", "string", "dependent variable column", true),
						new ParamSpec("independent", "string", "comma list of independent variable columns", true)),
				1, 1, false);
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object upstream = ctx.soleInput();
			if (!(upstream instanceof Table table)) {
				throw new IllegalStateException(
						"explanation-standard node '" + node.id() + "' needs a table upstream");
			}
			String dependent = String.valueOf(node.params().get("dependent"));
			List<String> independent = NodeData.features(
					String.valueOf(node.params().get("independent")));
			double[] y = NodeData.vector(table, dependent);
			double[][] x = NodeData.matrix(table, independent);
			OLSMultipleLinearRegression ols = new OLSMultipleLinearRegression();
			ols.newSampleData(y, x);
			double[] beta = ols.estimateRegressionParameters();
			double[] se = ols.estimateRegressionParametersStandardErrors();
			double[] residuals = ols.estimateResiduals();
			int df = y.length - beta.length;
			TDistribution dist = new TDistribution(df);
			double ssRes = 0;
			double mean = java.util.Arrays.stream(y).average().orElse(0);
			double ssTot = 0;
			for (int i = 0; i < y.length; i++) {
				ssRes += residuals[i] * residuals[i];
				ssTot += (y[i] - mean) * (y[i] - mean);
			}
			double r2 = ssTot == 0 ? 1.0 : 1 - ssRes / ssTot;
			double adjusted = df <= 0 ? r2 : 1 - (1 - r2) * (y.length - 1.0) / df;
			double rmse = Math.sqrt(ssRes / y.length);
			StringBuilder report = new StringBuilder();
			report.append("# Standard explanation - ").append(dependent).append("\n\n");
			report.append(String.format("Model: %s ~ %s (n=%d, residual df=%d)%n%n",
					dependent, String.join(" + ", independent), y.length, df));
			report.append(String.format("Model summary: R2 = %.7f, adjusted R2 = %.7f, RMSE = %.7f%n%n",
					r2, adjusted, rmse));
			report.append("Coefficient table\n\n");
			report.append("| term | estimate | std error | t value | p value |\n");
			report.append("|---|---|---|---|---|\n");
			for (int i = 0; i < beta.length; i++) {
				double tValue = se[i] == 0 ? 0 : beta[i] / se[i];
				double pValue = 2 * dist.cumulativeProbability(-Math.abs(tValue));
				report.append(String.format("| %s | %.7f | %.7f | %.7f | %.7f |%n",
						i == 0 ? "intercept" : independent.get(i - 1), beta[i], se[i], tValue, pValue));
			}
			report.append("\nSignificance statements\n\n");
			for (int i = 1; i < beta.length; i++) {
				double tValue = se[i] == 0 ? 0 : beta[i] / se[i];
				double pValue = 2 * dist.cumulativeProbability(-Math.abs(tValue));
				report.append(String.format("- %s is %ssignificant at alpha=0.05 (p = %.7f)%n",
						independent.get(i - 1), pValue < 0.05 ? "" : "not ", pValue));
			}
			report.append(String.format("- The model explains %.1f%% of the variance in %s.%n",
					r2 * 100, dependent));
			report.append("\nResiduals vs fitted: mean residual = ");
			double resMean = java.util.Arrays.stream(residuals).average().orElse(0);
			double resSd = 0;
			for (double r : residuals) {
				resSd += (r - resMean) * (r - resMean);
			}
			report.append(String.format("%.7f, sd = %.7f (plot: residuals-plot node)%n",
					resMean, Math.sqrt(resSd / Math.max(1, residuals.length - 1))));
			java.nio.file.Path target = ctx.workDir().resolve("standard-report.md");
			try {
				java.nio.file.Files.writeString(target, report.toString());
			} catch (java.io.IOException e) {
				throw new IllegalStateException(
						"explanation-standard node '" + node.id() + "' could not write its report: "
								+ e.getMessage(), e);
			}
			return table;
		};
	}
}
