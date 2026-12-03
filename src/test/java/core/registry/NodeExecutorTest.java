package core.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.engine.RunState;
import core.model.Node;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.tablesaw.api.Table;

/**
 * Golden tests for the registry's fifteen types: typed descriptors (palette + grounding
 * digest source), seed-pure executors, exact metrics on shipped fixtures.
 */
class NodeExecutorTest {

	@TempDir
	Path workDir;

	private static final List<String> KINDS = List.of(
			"import-csv", "clean-drop-missing", "equation", "ols-regression", "random-forest", "knn-classify",
			"svm-classify", "eval-regression", "eval-classification", "residuals-plot", "prediction-table",
			"scatter-plot", "explanation-standard", "explanation-model", "prepare", "boosted-regression");

	private Object run(String type, Node node, Map<String, Object> inputs) throws Exception {
		NodeExecutor executor = NodeRegistry.standard().get(type).executor();
		return executor.execute(node, new NodeContext(7L, workDir, 0, inputs));
	}

	private Table fixture(String name) throws Exception {
		Path csv = workDir.resolve(name);
		if (!Files.exists(csv)) {
			Files.copy(Path.of("src/test/resources/fixtures").resolve(name), csv);
		}
		return Table.read().csv(csv.toFile());
	}

	@Test
	void allSixteenTypesShipAsTypedDescriptors() {
		NodeRegistry registry = NodeRegistry.standard();
		assertEquals(KINDS.size(), registry.descriptors().size(),
				"registry ships exactly the sixteen: the eleven plus equation, explanation-standard,"
						+ " prepare, boosted-regression and explanation-model");
		assertTrue(registry.descriptors().stream().map(NodeDescriptor::type).toList().containsAll(KINDS));
		for (NodeDescriptor d : registry.descriptors()) {
			assertTrue(d.purpose() != null && !d.purpose().isBlank(), d.type() + " states its purpose");
			for (ParamSpec p : d.params()) {
				assertTrue(p.type().equals("string") || p.type().equals("number") || p.type().equals("boolean"),
						d.type() + " param " + p.name() + " is typed");
			}
		}
		NodeDescriptor ols = registry.get("ols-regression").descriptor();
		assertTrue(ols.params().stream().anyMatch(p -> p.name().equals("target") && p.required()));
		assertTrue(registry.get("random-forest").descriptor().seedAware(), "model family is seed-aware");
		assertFalse(registry.get("knn-classify").descriptor().seedAware(),
				"kNN is deterministic: it never reads the run seed");
		assertFalse(registry.get("svm-classify").descriptor().seedAware(),
				"SVM is deterministic: it never reads the run seed");
		assertEquals(0, registry.get("import-csv").descriptor().inputs(), "import is a root");
	}

	@Test
	void prepareImputesTheGapsAndSelectsTheModellingColumns() throws Exception {
		Table data = fixture("gradrate.csv");
		Object out = run("prepare",
				new Node("p", "prepare", Map.of("target", "gradrate", "features", "hours,attendance")),
				Map.of("in-1", data));

		Table prepared = (Table) out;
		assertEquals(List.of("gradrate", "hours", "attendance"), prepared.columnNames(),
				"the target and the features are kept, the rest is dropped");
		for (int r = 0; r < prepared.rowCount(); r++) {
			assertFalse(Double.isNaN(prepared.numberColumn("hours").getDouble(r)),
					"no gap survives the imputation");
		}
	}

	@Test
	void prepareOneHotEncodesTheCategoricalColumns() throws Exception {
		tech.tablesaw.api.StringColumn fat = tech.tablesaw.api.StringColumn.create("Fat");
		tech.tablesaw.api.DoubleColumn mrp = tech.tablesaw.api.DoubleColumn.create("MRP");
		tech.tablesaw.api.DoubleColumn sales = tech.tablesaw.api.DoubleColumn.create("Sales");
		fat.append("Low Fat");
		fat.append("low fat");
		fat.append("Regular");
		fat.append("Low Fat");
		mrp.append(100.0);
		mrp.append(200.0);
		mrp.append(300.0);
		mrp.append(400.0);
		sales.append(10.0);
		sales.append(20.0);
		sales.append(30.0);
		sales.append(40.0);
		Table data = Table.create(fat, mrp, sales);
		Object out = run("prepare", new Node("p", "prepare", Map.of("target", "Sales",
				"features", "MRP", "encode", "Fat")), Map.of("in-1", data));

		Table prepared = (Table) out;
		assertEquals(List.of("Sales", "MRP", "Fat_Low_Fat", "Fat_Regular"), prepared.columnNames(),
				"case-only spellings are one category, named after the first spelling seen");
		assertEquals(3.0, prepared.numberColumn("Fat_Low_Fat").getDouble(0)
				+ prepared.numberColumn("Fat_Low_Fat").getDouble(1)
				+ prepared.numberColumn("Fat_Low_Fat").getDouble(3),
				"the three low-fat rows share their indicator");
		assertEquals(1.0, prepared.numberColumn("Fat_Regular").getDouble(2),
				"the regular row carries its own indicator");
	}

	@Test
	void theBoostedRegressorFitsTheTargetAndIsDeterministic() throws Exception {
		Table data = fixture("gradrate.csv");
		Node model = new Node("b", "boosted-regression",
				Map.of("target", "gradrate", "features", "hours,attendance", "rounds", "40", "eta", "0.3"));
		Table first = (Table) run("boosted-regression", model, Map.of("in-1", data));
		Table second = (Table) run("boosted-regression", model, Map.of("in-1", data));

		assertTrue(first.columnNames().contains("predicted"), "the model adds the prediction");
		org.junit.jupiter.api.Assertions.assertArrayEquals(first.numberColumn("predicted").asDoubleArray(),
				second.numberColumn("predicted").asDoubleArray(),
				"the same seed gives the same predictions");

		double[] actual = first.numberColumn("gradrate").asDoubleArray();
		double[] predicted = first.numberColumn("predicted").asDoubleArray();
		double ssRes = 0;
		double mean = java.util.Arrays.stream(actual).average().orElse(0);
		double ssTot = 0;
		for (int i = 0; i < actual.length; i++) {
			ssRes += (actual[i] - predicted[i]) * (actual[i] - predicted[i]);
			ssTot += (actual[i] - mean) * (actual[i] - mean);
		}
		double r2 = 1 - ssRes / ssTot;
		assertTrue(r2 > 0.9, "the boosted model fits the fixture: r2 = " + r2);
	}

	@Test
	void olsRecoversTheKnownCoefficientsOnTheFixture() throws Exception {
		Table data = fixture("gradrate.csv");
		Object out = run("ols-regression",
				new Node("m", "ols-regression", Map.of("target", "gradrate", "features", "hours,attendance")),
				Map.of("data", data));
		tech.tablesaw.api.Table shaped = (tech.tablesaw.api.Table) out;
		assertTrue(shaped.columnNames().contains("predicted"),
				"the shared model-node output carries the fitted values");
		assertEquals(data.rowCount(), shaped.rowCount(), "the upstream rows pass through");
		// the coefficient summary lives on as the coefficients.csv artifact, same precision
		tech.tablesaw.api.Table summary = tech.tablesaw.api.Table.read()
				.csv(workDir.resolve("coefficients.csv").toFile());
		double hours = summary.where(summary.stringColumn("term").isEqualTo("hours")).numberColumn("coefficient")
				.getDouble(0);
		double attendance = summary.where(summary.stringColumn("term").isEqualTo("attendance"))
				.numberColumn("coefficient").getDouble(0);
		assertEquals(3.0, hours, 1e-6, "the surface is exactly 40 + 3h + 2a");
		assertEquals(2.0, attendance, 1e-6);
	}

	@Test
	void knnAndSvmClassifyTheirFixturesAboveThreshold() throws Exception {
		Table iris = fixture("iris45.csv");
		Table knnOut = (Table) run("knn-classify",
				new Node("m", "knn-classify",
						Map.of("target", "species", "features", "sepal_len,sepal_wid,petal_len,petal_wid", "k", 3)),
				Map.of("data", iris));
		assertTrue(accuracy(knnOut, "species", "predicted") >= 0.9, "kNN separates the iris subset");

		Table colon = fixture("colon40.csv");
		Table svmOut = (Table) run("svm-classify",
				new Node("m", "svm-classify",
						Map.of("target", "label", "features", "gene_a,gene_b,gene_c", "c", 1.0)),
				Map.of("data", colon));
		assertTrue(accuracy(svmOut, "label", "predicted") >= 0.8, "SVM separates the colon fixture");
	}

	@Test
	void theSvmVotesOneAgainstOneOverMultiClassLabels() throws Exception {
		Table iris = fixture("iris45.csv");
		Node model = new Node("m", "svm-classify", Map.of("target", "species",
				"features", "sepal_len,sepal_wid,petal_len,petal_wid"));
		Table first = (Table) run("svm-classify", model, Map.of("data", iris));
		Table second = (Table) run("svm-classify", model, Map.of("data", iris));

		assertTrue(accuracy(first, "species", "predicted") >= 0.9,
				"one-vs-one separates the three species: " + accuracy(first, "species", "predicted"));
		assertEquals(first.stringColumn("predicted").asList(),
				second.stringColumn("predicted").asList(),
				"the pairwise vote is deterministic");
	}

	@Test
	void theClassificationEvalGatesTheAccuracy() throws Exception {
		Table iris = fixture("iris45.csv");
		Table scored = (Table) run("svm-classify", new Node("m", "svm-classify",
				Map.of("target", "species", "features", "sepal_len,sepal_wid,petal_len,petal_wid")),
				Map.of("data", iris));
		Table passing = (Table) run("eval-classification", new Node("e", "eval-classification",
				Map.of("actual", "species", "predicted", "predicted", "gate", ">0.9", "out", "ok.csv")),
				Map.of("in-1", scored));
		assertEquals(scored, passing, "a passing gate still threads the rows on");

		org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
				() -> run("eval-classification", new Node("e2", "eval-classification",
						Map.of("actual", "species", "predicted", "predicted", "gate", "<0.9")),
						Map.of("in-1", scored)),
				"a failed accuracy gate stops the node loudly");
	}

	@Test
	void theModelExplanationReportsTheErrorsItSees() throws Exception {
		Table iris = fixture("iris45.csv");
		Table scored = (Table) run("svm-classify", new Node("m", "svm-classify",
				Map.of("target", "species", "features", "sepal_len,sepal_wid,petal_len,petal_wid")),
				Map.of("data", iris));
		Node explain = new Node("x", "explanation-model", Map.of("actual", "species",
				"predicted", "predicted", "features", "sepal_len,sepal_wid,petal_len,petal_wid",
				"out", "explanation.csv"));
		Object passThrough = run("explanation-model", explain, Map.of("in-1", scored));
		assertEquals(scored, passThrough, "the explanation annotates, it does not consume");

		Table report = Table.read().csv(workDir.resolve("explanation.csv").toFile());
		List<String> metrics = report.stringColumn("metric").asList();
		assertTrue(metrics.contains("accuracy"), "the headline accuracy is reported");
		assertTrue(metrics.stream().anyMatch(m -> m.startsWith("recall:")),
				"per-class recall is reported");
		assertTrue(metrics.stream().anyMatch(m -> m.startsWith("precision:")),
				"per-class precision is reported");
		assertTrue(metrics.contains("profile:petal_len"), "the error profile covers the features");

		String firstReport = Files.readString(workDir.resolve("explanation.csv"));
		run("explanation-model", explain, Map.of("in-1", scored));
		assertEquals(firstReport, Files.readString(workDir.resolve("explanation.csv")),
				"the explanation is deterministic by construction");
	}

	@Test
	void forestIsSeedPureSameSeedIdenticalDifferentSeedDiffers() throws Exception {
		Table data = fixture("gradrate.csv");
		Map<String, Object> params = Map.of("target", "gradrate", "features", "hours,attendance", "trees", 12);
		Table a = (Table) run("random-forest", new Node("m", "random-forest", params), Map.of("data", data));
		Table b = (Table) run("random-forest", new Node("m", "random-forest", params), Map.of("data", data));
		assertEquals(a.rowCount(), b.rowCount());
		for (int i = 0; i < a.rowCount(); i++) {
			assertEquals(a.numberColumn("predicted").getDouble(i), b.numberColumn("predicted").getDouble(i), 1e-12,
					"same seed, same forest, row " + i);
		}
		Table otherSeed = (Table) run("random-forest",
				new Node("m2", "random-forest", params), Map.of("data", data),
				(21L));
		assertNotEquals(a.numberColumn("predicted").getDouble(0), otherSeed.numberColumn("predicted").getDouble(0),
				"a different seed moves the ensemble");
	}

	private Object run(String type, Node node, Map<String, Object> inputs, long seed) throws Exception {
		NodeExecutor executor = NodeRegistry.standard().get(type).executor();
		return executor.execute(node, new NodeContext(seed, workDir, 0, inputs));
	}

	@Test
	void evalNodesScoreThroughAndLandMetricsArtifacts() throws Exception {
		Table scored = Table.create()
				.addColumns(tech.tablesaw.api.DoubleColumn.create("actual", new double[] { 1, 2, 3, 4 }))
				.addColumns(tech.tablesaw.api.DoubleColumn.create("predicted", new double[] { 1, 2, 3, 6 }));
		Table reg = (Table) run("eval-regression",
				new Node("e", "eval-regression",
						Map.of("actual", "actual", "predicted", "predicted", "out", "reg-metrics.csv")),
				Map.of("scored", scored));
		assertEquals(4, reg.rowCount(), "the scored rows pass through so chains can thread");
		Table regMetrics = Table.read().csv(workDir.resolve("reg-metrics.csv").toFile());
		assertEquals(3, regMetrics.rowCount(), "r2, rmse, mae");
		assertEquals(1.0, metric(regMetrics, "rmse"), 1e-9, "rmse of residuals (0,0,0,2)");
		assertEquals(0.5, metric(regMetrics, "mae"), 1e-9, "mae of residuals (0,0,0,2)");

		Table cls = Table.create()
				.addColumns(tech.tablesaw.api.StringColumn.create("actual", new String[] { "a", "a", "b", "b" }))
				.addColumns(tech.tablesaw.api.StringColumn.create("predicted", new String[] { "a", "b", "b", "b" }));
		Table clsOut = (Table) run("eval-classification",
				new Node("e2", "eval-classification",
						Map.of("actual", "actual", "predicted", "predicted", "out", "cls-metrics.csv")),
				Map.of("scored", cls));
		assertEquals(4, clsOut.rowCount(), "classification scores through as well");
		Table clsMetrics = Table.read().csv(workDir.resolve("cls-metrics.csv").toFile());
		assertEquals(0.75, metric(clsMetrics, "accuracy"), 1e-9, "3 of 4 correct");
	}

	private double metric(Table metrics, String name) {
		return metrics.where(metrics.stringColumn("metric").isEqualTo(name)).numberColumn("value").getDouble(0);
	}

	private double accuracy(Table scored, String actualCol, String predictedCol) {
		int hits = 0;
		for (int i = 0; i < scored.rowCount(); i++) {
			if (scored.getString(i, actualCol).equals(scored.getString(i, predictedCol))) {
				hits++;
			}
		}
		return (double) hits / scored.rowCount();
	}

	@Test
	void plotsAndTablesProduceNonEmptyArtifacts() throws Exception {
		Table data = fixture("gradrate.csv");
		Table scored = data.copy();
		scored.addColumns(tech.tablesaw.api.DoubleColumn.create("predicted",
				data.numberColumn("gradrate").asDoubleArray()));

		run("residuals-plot",
				new Node("p1", "residuals-plot", Map.of("actual", "gradrate", "predicted", "predicted", "out",
						"residuals.png")),
				Map.of("data", scored));
		run("scatter-plot",
				new Node("p2", "scatter-plot", Map.of("x", "hours", "y", "gradrate", "out", "scatter.png")),
				Map.of("data", scored));
		run("prediction-table", new Node("p3", "prediction-table", Map.of("out", "predictions.csv")),
				Map.of("data", scored));

		assertTrue(Files.size(workDir.resolve("residuals.png")) > 1000, "residual plot is a real PNG");
		assertTrue(Files.size(workDir.resolve("scatter.png")) > 1000, "scatter plot is a real PNG");
		assertTrue(Files.size(workDir.resolve("predictions.csv")) > 20, "prediction table artifact written");
	}

	@Test
	void cleanDropMissingDropsOrFills() throws Exception {
		Path csv = workDir.resolve("messy.csv");
		Files.writeString(csv, "a,b\n1,2\n,4\n5,\n7,8\n");
		Table messy = Table.read().csv(csv.toFile());
		Table dropped = (Table) run("clean-drop-missing",
				new Node("c1", "clean-drop-missing", Map.of("mode", "drop")), Map.of("data", messy));
		assertEquals(2, dropped.rowCount(), "rows with any missing value drop");

		Table filled = (Table) run("clean-drop-missing",
				new Node("c2", "clean-drop-missing", Map.of("mode", "fill", "value", 0)), Map.of("data", messy));
		assertEquals(4, filled.rowCount(), "fill keeps all rows");
		assertEquals(0.0, filled.numberColumn("a").getDouble(1), 1e-9, "missing a filled with the param value");
	}
}
