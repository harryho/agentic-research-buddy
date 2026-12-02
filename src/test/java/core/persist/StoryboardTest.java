package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.FlowDocument;
import core.model.Node;
import core.model.Provenance;
import core.model.Wire;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A saved canvas view: the flow's nodes, wires and node positions, saved under a name and
 * reopened as the same view.
 */
class StoryboardTest {

	@TempDir
	Path workDir;

	private static FlowDocument gradRateFlow() {
		return new FlowDocument("gradrate-ols", 1,
				List.of(
						new Node("import-1", "import-csv", Map.of("path", "gradrate.csv")),
						new Node("ols-1", "ols-regression",
								Map.of("target", "gradrate", "features", "hours,attendance"))),
				List.of(new Wire("import-1", "ols-1")), 42L,
				new Provenance("hand-built", "human", "2026-12-02T00:00:00Z"), "thread-gradrate",
				List.of());
	}

	@Test
	void aSavedViewReopensWithTheSameNodesWiresAndPositions() throws Exception {
		Storyboards boards = new Storyboards(workDir.resolve("workspace"));
		FlowDocument flow = gradRateFlow();
		Map<String, double[]> positions = new LinkedHashMap<>();
		positions.put("import-1", new double[] { 30, 40 });
		positions.put("ols-1", new double[] { 245, 95 });

		boards.save("map-grad-2024", flow, positions);

		assertEquals(List.of("map-grad-2024"), boards.names(), "the saved view is listed");
		Storyboards.Storyboard board = boards.open("map-grad-2024").orElseThrow();
		assertEquals(flow.nodes(), board.flow().nodes(), "the same nodes come back");
		assertEquals(flow.wires(), board.flow().wires(), "the same wires come back");
		assertEquals(flow.nodes().get(0).params(), board.flow().nodes().get(0).params(),
				"the same parameters come back");
		assertEquals(2, board.positions().size(), "the node positions come back");
		assertEquals(245.0, board.positions().get("ols-1")[0], "the position is the saved one");
		assertEquals(95.0, board.positions().get("ols-1")[1], "the position is the saved one");
	}

	@Test
	void aSavedViewIsAGateOfItsOwnKindOfFile() throws Exception {
		Storyboards boards = new Storyboards(workDir.resolve("workspace"));
		boards.save("map-audit-flow", gradRateFlow(), Map.of());

		assertTrue(java.nio.file.Files.exists(
				workDir.resolve("workspace").resolve("library").resolve("storyboards")
						.resolve("map-audit-flow.storyboard.json")),
				"the view is a plain file under the workspace");
		assertEquals(List.of("map-audit-flow"), boards.names(), "the view lists by name");
	}

	@Test
	void anIllegalNameNeverWritesOutsideTheStoryboardsFolder() throws Exception {
		Storyboards boards = new Storyboards(workDir.resolve("workspace"));
		assertThrows(IllegalArgumentException.class,
				() -> boards.save("../escape", gradRateFlow(), Map.of()),
				"a traversal name is refused");
		assertEquals(List.of(), boards.names(), "nothing was written");
	}
}
