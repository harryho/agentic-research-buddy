package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.FlowEngine;
import core.engine.GateState;
import core.engine.RunConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every shipped demo - the three archetypes and the corpus conversions - loads, builds,
 * and runs COMPLETED on its own shipped dataset, with artifacts. Shipped content that
 * cannot run green does not ship.
 */
class ShippedDemosTest {

	@TempDir
	Path workDir;

	@Test
	void everyShippedDemoRunsGreenOnItsOwnData() throws Exception {
		Library library = new Library(workDir);
		{
			List<String> demos = library.demos();
			assertEquals(7, demos.size(), "three archetypes plus four corpus conversions: "
					+ demos);
			for (String demo : demos) {
				assertRunsGreen(library, demo);
			}
			// the sketch's case-study flows seed on first launch, inside their folders
			for (Library.FlowRef ref : List.of(new Library.FlowRef("Audit-2026", "audit-enrol"),
					new Library.FlowRef("Audit-2026", "audit-grad"),
					new Library.FlowRef("Enquirer", "enquiry-trend"))) {
				assertFalse(library.versions(ref).isEmpty(),
						"the " + ref.key() + " case study seeds on first launch");
			}
		}
	}

	private static void assertFalse(boolean condition, String message) {
		if (condition) {
			throw new AssertionError(message);
		}
	}

	private static void assertRunsGreen(Library library, String demo) throws Exception {
		Path workspace = Files.createTempDirectory("demo-run-" + demo);
		Library demoLibrary = new Library(workspace);
		demoLibrary.createProject("probe");
		core.model.FlowDocument doc = demoLibrary.copyDemo(demo, "probe");
		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(workspace));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "buddy");
		engine.userConfirmBuild("card-1", "buddy");
		engine.materialize("buddy");
		engine.userConfirmRun("buddy");
		engine.startRun("buddy").future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(GateState.COMPLETED, engine.gateState(),
				demo + " runs green on its shipped data");
		// each demo declares the artifacts its nodes write; the run must land at least one
		boolean hasArtifact;
		try (var files = Files.list(workspace)) {
			hasArtifact = files.anyMatch(p -> {
				String name = p.getFileName().toString();
				return (name.endsWith(".csv") || name.endsWith(".png"))
						&& !name.equals("gradrate.csv") && !name.equals("colon.csv")
						&& !name.equals("iris.csv") && !name.equals("alumni1.txt")
						&& !name.equals("Audit.txt") && !name.equals("Enquirer.txt")
						&& !name.equals("X4capital.txt");
			});
		}
		assertTrue(hasArtifact, demo + " lands a real run artifact");
	}
}
