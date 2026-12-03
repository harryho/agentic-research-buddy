package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.FlowEngine;
import core.engine.GateState;
import core.engine.RunConfig;
import core.model.FlowDocument;
import core.model.Node;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The converted corpus flows as shipped: each demo document is entirely our node kinds on
 * the legacy chain, and it runs COMPLETED on its own shipped dataset, landing its metric
 * artifact under the legacy gate it carried over.
 */
class CorpusDemoTest {

	/** One converted flow: the chain we must have shipped, its data and its gate. */
	private record Converted(String demo, List<String> chain, String data, String artifact,
			String gate) {
	}

	private static final List<Converted> CONVERTED = List.of(
			new Converted("xgb-bigmart",
					List.of("import-csv", "prepare", "boosted-regression", "eval-regression"),
					"bigmart-train.csv", "xgb-rmse.csv", "<1200"),
			new Converted("mlr3-iris",
					List.of("import-csv", "svm-classify", "eval-classification", "explanation-model"),
					"iris-rmls.csv", "mlr3-accuracy.csv", ">0.9"));

	@TempDir
	Path workDir;

	@Test
	void everyConvertedFlowIsOursAndRunsGreenUnderItsLegacyGate() throws Exception {
		for (Converted converted : CONVERTED) {
			Library library = new Library(workDir);
			library.createProject(converted.demo());
			FlowDocument doc = library.copyDemo(converted.demo(), converted.demo());

			List<String> types = doc.nodes().stream().map(Node::type).toList();
			assertEquals(converted.chain(), types,
					converted.demo() + ": the legacy chain, all in our kinds: " + types);
			assertEquals(converted.data(), doc.nodes().stream()
					.filter(n -> n.type().equals("import-csv")).findFirst().orElseThrow()
					.params().get("path"), converted.demo() + " reads its own shipped dataset");
			Node eval = doc.nodes().stream()
					.filter(n -> n.type().startsWith("eval-")).findFirst().orElseThrow();
			assertEquals(converted.gate(), eval.params().get("gate"),
					converted.demo() + ": the legacy gate travels");

			Path runDir = Files.createTempDirectory("corpus-run-" + converted.demo());
			Files.copy(workDir.resolve(converted.data()), runDir.resolve(converted.data()));
			FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(runDir));
			engine.restore(doc);
			engine.propose(engine.document(), "card-1", "buddy");
			engine.userConfirmBuild("card-1", "buddy");
			engine.materialize("buddy");
			engine.userConfirmRun("buddy");
			engine.startRun("buddy").future().get(600, java.util.concurrent.TimeUnit.SECONDS);
			assertEquals(GateState.COMPLETED, engine.gateState(),
					converted.demo() + " runs green: " + engine.runLogReplay());
			assertTrue(Files.exists(runDir.resolve(converted.artifact())),
					converted.demo() + " lands its metric artifact");
		}
	}
}
