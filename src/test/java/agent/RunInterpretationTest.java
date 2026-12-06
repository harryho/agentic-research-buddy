package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.GateState;
import core.engine.RunConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The chat interprets runs: after a run lands its artifacts, the grounding for a
 * "what happened" answer carries the run's metric artifacts - the coefficient rows the
 * human asks about are citable, and a failed run routes into the diagnosis loop.
 */
class RunInterpretationTest {

	@TempDir
	Path workDir;

	@Test
	void theGroundingCarriesTheRunArtifactsAfterACompletedRun() throws Exception {
		Files.writeString(workDir.resolve("gradrate.csv"),
				"hours,attendance,gradrate\n2,3,50\n4,5,70\n6,4,80\n8,6,90\n");
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(7L).workDir(workDir));
		core.model.FlowDocument doc = new core.model.FlowDocument("gradrate-ols", 1,
				List.of(new core.model.Node("import-1", "import-csv",
								Map.of("path", "gradrate.csv")),
						new core.model.Node("ols-1", "ols-regression",
								Map.of("target", "gradrate", "features", "hours")),
						new core.model.Node("eval-1", "eval-regression",
								Map.of("actual", "gradrate", "predicted", "predicted"))),
				List.of(new core.model.Wire("import-1", "ols-1"),
						new core.model.Wire("ols-1", "eval-1")),
				7L, new core.model.Provenance("hand-built", "harry", "2026-12-04T09:00:00Z"),
				"thread-gradrate", List.of());
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "agent");
		engine.userConfirmBuild("card-1", "agent");
		engine.materialize("agent");
		engine.userConfirmRun("agent");
		engine.startRun("agent").future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(GateState.COMPLETED, engine.gateState());

		// the grounding the chat assembles for a post-run "what happened" turn
		var order = Grounding.assembleOrder(engine,
				new core.model.RequirementThread("thread-gradrate", List.of()), workDir,
				List.of("gradrate.csv"), engine.runLogReplay());
		assertTrue(order.stream().anyMatch(source -> source.id().startsWith("run-artifact:")),
				"the run's metric artifacts are citable sources: " + order.stream()
						.map(source -> source.id()).toList());

		// at the ceiling budget the artifact's rows still travel; the small 4000 floor
		// truncates the tail sources, so the clamp behavior is pinned in ModelCatalogTest
		String groundingText = Grounding.assemble(32000, order).text();
		assertTrue(groundingText.contains("coefficients"),
				"the OLS coefficient artifact is in the grounding");
		assertTrue(engine.runLogReplay().size() > 4, "the run log is present for the answer");
	}
}
