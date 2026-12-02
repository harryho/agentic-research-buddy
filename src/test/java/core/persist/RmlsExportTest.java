package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.FlowDocument;
import core.model.Node;
import core.model.Wire;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The legacy writer: a flow that leaves as a legacy graph and comes back as the same
 * flow - same nodes, same wires, same parameters - and a flow the legacy graph cannot
 * express is refused by name rather than quietly degraded.
 */
class RmlsExportTest {

	@TempDir
	Path workDir;

	/** The ancestor's own shape: import -> equation -> ols -> two evaluations -> report. */
	private static FlowDocument alumniChain() {
		return new FlowDocument("alumni", 1,
				List.of(
						new Node("IMD_1", "import-csv",
								Map.of("path", "alumni1.txt", "separator", "\\t")),
						new Node("SR_1", "equation",
								Map.of("dependent", "AlumniGivingRate", "independent", "StudentFacultyRatio")),
						new Node("OLS_1", "ols-regression",
								Map.of("target", "AlumniGivingRate", "features", "StudentFacultyRatio")),
						new Node("R-square_1", "eval-regression",
								Map.of("actual", "AlumniGivingRate", "predicted", "predicted",
										"statistic", "adjusted-r2", "gate", ">0.50")),
						new Node("P-value_1", "eval-regression",
								Map.of("actual", "AlumniGivingRate", "predicted", "predicted",
										"statistic", "p-values", "gate", "<0.10")),
						new Node("STD_1", "explanation-standard",
								Map.of("dependent", "AlumniGivingRate", "independent", "StudentFacultyRatio"))),
				List.of(new Wire("IMD_1", "SR_1"), new Wire("SR_1", "OLS_1"),
						new Wire("OLS_1", "R-square_1"), new Wire("R-square_1", "P-value_1"),
						new Wire("P-value_1", "STD_1")),
				42L, new core.model.Provenance("imported", "legacy:alumni.rmls", "2026-12-02T00:00:00Z"),
				"thread-alumni", List.of());
	}

	@Test
	void aFlowComesBackFromTheLegacyGraphAsTheSameFlow() throws Exception {
		FlowDocument original = alumniChain();
		Path file = workDir.resolve("alumni.rmls");

		RmlsExportAdapter.export(original, file);
		assertTrue(Files.size(file) > 0, "the legacy graph is written");

		RmlsImportAdapter.Imported imported = RmlsImportAdapter.importFlow(file);
		FlowDocument back = imported.document();

		assertEquals(original.nodes().size(), back.nodes().size(), "the same nodes come back");
		assertEquals(original.wires().size(), back.wires().size(), "the same wires come back");
		assertEquals(original.nodes().stream().map(Node::id).toList(),
				back.nodes().stream().map(Node::id).toList(), "the nodes keep their ids");
		assertEquals(original.wires().stream().map(w -> w.from() + "->" + w.to()).toList(),
				back.wires().stream().map(w -> w.from() + "->" + w.to()).toList(), "the wires are verbatim");

		Map<String, Node> byId = new java.util.HashMap<>();
		back.nodes().forEach(n -> byId.put(n.id(), n));
		assertEquals("import-csv", byId.get("IMD_1").type(), "the import comes back as an import");
		assertEquals("alumni1.txt", byId.get("IMD_1").params().get("path"), "the dataset rides along");
		assertEquals("\\t", byId.get("IMD_1").params().get("separator"), "the separator rides along");
		assertEquals("AlumniGivingRate", byId.get("OLS_1").params().get("target"),
				"the formula rides along");
		assertEquals("adjusted-r2", byId.get("R-square_1").params().get("statistic"),
				"the adjusted-R² evaluation keeps its statistic");
		assertEquals("p-values", byId.get("P-value_1").params().get("statistic"),
				"the p-value evaluation keeps its statistic - the legacy key decides");
		assertEquals(">0.50", byId.get("R-square_1").params().get("gate"), "the legacy gate rides along");
		assertEquals("explanation-standard", byId.get("STD_1").type(), "the report comes back as a report");
	}

	@Test
	void aKindTheLegacyGraphCannotExpressIsRefusedByName() {
		FlowDocument withForest = new FlowDocument("forest", 1,
				List.of(
						new Node("import-1", "import-csv", Map.of("path", "data.csv")),
						new Node("forest-1", "random-forest", Map.of("target", "y", "features", "x"))),
				List.of(new Wire("import-1", "forest-1")), 42L,
				new core.model.Provenance("hand-built", "human", "2026-12-02T00:00:00Z"), "thread-1",
				List.of());

		IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
				() -> RmlsExportAdapter.export(withForest, workDir.resolve("forest.rmls")),
				"an inexpressible kind is refused");
		assertTrue(refusal.getMessage().contains("random-forest"),
				"the refusal names the kind: " + refusal.getMessage());
		assertTrue(Files.notExists(workDir.resolve("forest.rmls")),
				"a refused export writes nothing");
	}

	@Test
	void theAncestorsOwnFlowStillImportsAndExportsUnchanged() throws Exception {
		Path ancestor = Path.of("src/test/resources/legacy/alumni.rmls");
		RmlsImportAdapter.Imported imported = RmlsImportAdapter.importFlow(ancestor);
		Path file = workDir.resolve("round-trip.rmls");

		RmlsExportAdapter.export(imported.document(), file);
		RmlsImportAdapter.Imported back = RmlsImportAdapter.importFlow(file);

		assertEquals(imported.document().nodes().size(), back.document().nodes().size(),
				"the ancestor's chain survives the round trip");
		assertEquals(imported.document().wires().stream().map(w -> w.from() + "->" + w.to()).toList(),
				back.document().wires().stream().map(w -> w.from() + "->" + w.to()).toList(),
				"the ancestor's wires survive the round trip");
	}
}
