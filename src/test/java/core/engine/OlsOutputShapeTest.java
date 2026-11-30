package core.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.FlowDocument;
import core.model.Node;
import core.model.Wire;
import core.registry.NodeRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.tablesaw.api.DoubleColumn;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;

/**
 * The shared model-node output shape: OLS passes its upstream table through with a
 * predicted column (least-squares fitted values), and the coefficient summary moves to a
 * coefficients.csv artifact in the run's workspace. This is what lets an evaluation node
 * consume an OLS output like any other model's.
 */
class OlsOutputShapeTest {

	@TempDir
	Path workDir;

	private Table linearData() {
		int n = 10;
		StringColumn x = StringColumn.create("x");
		DoubleColumn y = DoubleColumn.create("y");
		for (int i = 0; i < n; i++) {
			x.append(String.valueOf(i));
			y.append(1 + 2 * i);
		}
		return Table.create(x, y);
	}

	private Object run(Node node, Map<String, Object> inputs) throws Exception {
		NodeExecutor executor = NodeRegistry.standard().get(node.type()).executor();
		return executor.execute(node, new NodeContext(7L, workDir, 0, inputs));
	}

	@Test
	void upstreamRowsPassThroughWithLeastSquaresPredictions() throws Exception {
		Table data = linearData();
		Table out = (Table) run(new Node("m", "ols-regression", Map.of("target", "y", "features", "x")),
				Map.of("data", data));
		assertEquals(data.rowCount(), out.rowCount(), "the upstream rows pass through");
		assertNotNull(out.column("predicted"), "the predicted column exists");
		for (int i = 0; i < data.rowCount(); i++) {
			double expected = data.numberColumn("y").getDouble(i);
			assertEquals(expected, out.numberColumn("predicted").getDouble(i), 1e-8,
					"the perfect linear fit reproduces the target exactly");
		}
		assertEquals(data.columnCount() + 1, out.columnCount(),
				"the upstream columns plus predicted - nothing else");
	}

	@Test
	void theCoefficientSummaryLandsInTheWorkDir() throws Exception {
		run(new Node("m", "ols-regression", Map.of("target", "y", "features", "x")),
				Map.of("data", linearData()));
		Path csv = workDir.resolve("coefficients.csv");
		assertTrue(Files.exists(csv), "coefficients.csv is written to the run workspace");
		Table summary = Table.read().csv(csv.toFile());
		assertEquals("intercept", summary.stringColumn("term").get(0));
		assertEquals(1.0, summary.numberColumn("coefficient").getDouble(0), 1e-8);
		assertEquals("x", summary.stringColumn("term").get(1));
		assertEquals(2.0, summary.numberColumn("coefficient").getDouble(1), 1e-8);
	}

	@Test
	void anEvaluationCanNowConsumeAnOlsOutput() throws Exception {
		Files.writeString(workDir.resolve("data.csv"), "x,y\n0,1\n1,3\n2,5\n3,7\n");
		FlowDocument doc = new FlowDocument("ols-eval", 1,
				List.of(
						new Node("import-1", "import-csv", Map.of("path", "data.csv")),
						new Node("ols-1", "ols-regression", Map.of("target", "y", "features", "x")),
						new Node("eval-1", "eval-regression",
								Map.of("actual", "y", "predicted", "predicted"))),
				List.of(new Wire("import-1", "ols-1"), new Wire("ols-1", "eval-1")),
				7L, new core.model.Provenance("hand-built", "harry", "2026-11-24T10:00:00Z"),
				"thread-1", List.of());
		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(workDir));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "harry");
		engine.userConfirmBuild("card-1", "harry");
		engine.materialize("harry");
		engine.userConfirmRun("harry");
		core.engine.RunHandle handle = engine.startRun("harry");
		handle.future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(GateState.COMPLETED, engine.gateState(),
				"the gate accepts eval-after-OLS now that OLS carries the shared shape");
		assertTrue(Files.exists(workDir.resolve("metrics.csv")), "the evaluation artifact lands");
	}
}
