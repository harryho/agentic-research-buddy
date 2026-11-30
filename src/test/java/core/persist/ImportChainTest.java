package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.FlowEngine;
import core.engine.GateValidationException;
import core.engine.RunConfig;
import core.model.Wire;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The named import rule for legacy evaluation chains: the ancestor threaded its
 * evaluations one after another (eval -> eval), and our evaluation nodes pass scored
 * rows through, so the chain imports VERBATIM - every legacy wire keeps its endpoints.
 * Only wires that cannot be honored are dropped - self-wires, fan-in (the earlier
 * feeder stays), and cycle-closing wires - and each dropped edge is named in the
 * warnings, nothing silent.
 */
class ImportChainTest {

	@org.junit.jupiter.api.io.TempDir
	java.nio.file.Path workDir;

	private static RmlsImportAdapter.Imported import_(String resource) throws Exception {
		return RmlsImportAdapter.importFlow(Path.of("src/test/resources/legacy/" + resource));
	}

	private static Set<String> evalIds(RmlsImportAdapter.Imported imported) {
		return imported.document().nodes().stream()
				.filter(n -> n.type().startsWith("eval-"))
				.map(n -> n.id())
				.collect(Collectors.toSet());
	}

	@Test
	void theRealAlumniChainImportsVerbatim() throws Exception {
		RmlsImportAdapter.Imported imported = import_("alumni.rmls");
		List<Wire> wires = imported.document().wires();
		assertEquals(5, wires.size(), "the five legacy wires carry over as they were drawn");
		assertTrue(wires.stream().anyMatch(w -> w.from().equals("R-square_1229788286343")
				&& w.to().equals("P-value_1229788288187")),
				"the eval -> eval chain edge is kept, not rewired");
		assertTrue(wires.stream().anyMatch(w -> w.from().equals("OLS_1229788284281")
				&& w.to().equals("R-square_1229788286343")), "OLSE -> R-square is kept");
		assertTrue(wires.stream().anyMatch(w -> w.from().equals("P-value_1229788288187")
				&& w.to().equals("STD_1229788290937")), "P-value -> STD is kept");
		assertTrue(imported.warnings().stream().noneMatch(w -> w.contains("rewired to")),
				"nothing is rewired any more: " + imported.warnings());
		assertTrue(imported.warnings().stream().noneMatch(w -> w.contains("inert placeholder")),
				"every alumni cell maps to a real kind");
		assertTrue(imported.warnings().stream()
				.anyMatch(w -> w.contains("inherited its formula from equation node 'SR_1231512216828'")),
				"the formula inheritance is named: " + imported.warnings());
	}

	@Test
	void theSyntheticChainStaysExactlyAsDrawn() throws Exception {
		RmlsImportAdapter.Imported imported = import_("eval-chain.rmls");
		List<Wire> wires = imported.document().wires();
		assertEquals(3, wires.size(), "EST -> EA -> EB -> EC as the legacy file drew it");
		assertEquals(List.of("EST_1"),
				wires.stream().filter(w -> w.to().equals("EA_1")).map(Wire::from).toList(),
				"EA_1 keeps its legacy feeder");
		assertEquals(List.of("EA_1"),
				wires.stream().filter(w -> w.to().equals("EB_1")).map(Wire::from).toList(),
				"EB_1 keeps its legacy feeder");
		assertEquals(List.of("EB_1"),
				wires.stream().filter(w -> w.to().equals("EC_1")).map(Wire::from).toList(),
				"EC_1 keeps its legacy feeder");
		assertTrue(imported.warnings().stream().noneMatch(w -> w.contains("was dropped")),
				"a plain chain drops nothing: " + imported.warnings());
	}

	@Test
	void everyImportedNodeKeepsASingleInputPort() throws Exception {
		for (String resource : List.of("alumni.rmls", "eval-chain.rmls")) {
			RmlsImportAdapter.Imported imported = import_(resource);
			List<Wire> wires = imported.document().wires();
			Set<String> ids = imported.document().nodes().stream().map(n -> n.id())
					.collect(Collectors.toSet());
			for (String id : ids) {
				long inputs = wires.stream().filter(w -> w.to().equals(id)).count();
				assertTrue(inputs <= 1, resource + ": '" + id + "' receives " + inputs + " wires");
			}
		}
	}

	private static String cell(String id, String key) {
		return "<object class=\"com.rm.app.graph.RMGraphCell\">"
				+ "<void property=\"id\"><string>" + id + "</string></void>"
				+ "<void property=\"key\"><string>" + key + "</string></void>"
				+ "</object>";
	}

	private static String edge(String from, String to) {
		return "<object class=\"com.rm.app.graph.RMGraphEdge\">"
				+ "<void property=\"sourceId\"><string>" + from + "</string></void>"
				+ "<void property=\"targetId\"><string>" + to + "</string></void>"
				+ "</object>";
	}

	private static final String HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
			+ "<java version=\"1.6\" class=\"java.beans.XMLDecoder\">"
			+ "<object class=\"com.rm.app.graph.RMGraphModel\">";

	@Test
	void fanInKeepsTheEarlierFeederAndNamesTheDroppedEdge() throws Exception {
		// the pathological legacy shape: the evaluation has BOTH a chain edge and its own
		// direct data edge - whichever arrives first, the document ends single-input and
		// the dropped edge is named
		for (String order : List.of("chain-first", "data-first")) {
			String chainEdge = edge("EA_1", "EB_1");
			String dataEdge = edge("EST_1", "EB_1");
			String edges = "chain-first".equals(order) ? chainEdge + dataEdge : dataEdge + chainEdge;
			String xml = HEAD
					+ cell("EST_1", "estimation.ols")
					+ cell("EA_1", "evaluation.rsquare")
					+ cell("EB_1", "evaluation.pvalue")
					+ edge("EST_1", "EA_1")
					+ edges
					+ "</object></java>";
			Path file = workDir.resolve("pathological-" + order + ".rmls");
			Files.writeString(file, xml);
			RmlsImportAdapter.Imported imported = RmlsImportAdapter.importFlow(file);
			List<Wire> wires = imported.document().wires();
			String keptFrom = wires.stream().filter(w -> w.to().equals("EB_1")).map(Wire::from)
					.findFirst().orElseThrow();
			String droppedFrom = "chain-first".equals(order) ? "EST_1" : "EA_1";
			assertEquals("chain-first".equals(order) ? "EA_1" : "EST_1", keptFrom,
					order + ": the earlier feeder stays");
			assertTrue(imported.warnings().stream().anyMatch(w -> w.contains("fan-in refused")
					&& w.contains(droppedFrom) && w.contains("EB_1")),
					order + ": the dropped edge is named: " + imported.warnings());
		}
	}

	@Test
	void selfWiresAndCycleClosingEdgesAreNamedNotSilent() throws Exception {
		String xml = HEAD
				+ cell("A_1", "estimation.ols")
				+ cell("B_1", "evaluation.rsquare")
				+ cell("C_1", "evaluation.rsquare")
				+ edge("A_1", "B_1")
				+ edge("B_1", "A_1")
				+ edge("C_1", "C_1")
				+ "</object></java>";
		Path file = workDir.resolve("drops.rmls");
		Files.writeString(file, xml);
		RmlsImportAdapter.Imported imported = RmlsImportAdapter.importFlow(file);
		assertEquals(1, imported.document().wires().size(), "only the first edge survives");
		assertTrue(imported.warnings().stream().anyMatch(w -> w.contains("self-wire")
				&& w.contains("C_1")), "the self-wire is named: " + imported.warnings());
		assertTrue(imported.warnings().stream().anyMatch(w -> w.contains("close a wire cycle")
				&& w.contains("B_1") && w.contains("A_1")),
				"the cycle-closing edge is named: " + imported.warnings());
	}

	@Test
	void positionsVersionAndThreadSurviveTheImport() throws Exception {
		RmlsImportAdapter.Imported imported = import_("eval-chain.rmls");
		assertNotNull(imported.positions().get("EA_1"), "positions travel");
		assertEquals(1, imported.document().version(), "a fresh import is version 1");
		assertEquals("thread-eval-chain", imported.document().threadId(), "the thread id survives");
	}

	@Test
	void theGateStillRefusesTrueFanIn() throws Exception {
		java.nio.file.Files.writeString(java.nio.file.Path.of("target", "fanin.csv"), "x,y\n1,2\n");
		core.model.FlowDocument doc = new core.model.FlowDocument("fanin", 1,
				List.of(
						new core.model.Node("import-1", "import-csv", java.util.Map.of("path", "fanin.csv")),
						new core.model.Node("a", "clean-drop-missing", java.util.Map.of()),
						new core.model.Node("b", "clean-drop-missing", java.util.Map.of())),
				List.of(new Wire("import-1", "a"), new Wire("import-1", "b")),
				7L, new core.model.Provenance("hand-built", "harry", "2026-11-27T10:00:00Z"),
				"thread-1", List.of());
		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(java.nio.file.Path.of("target")));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "harry");
		engine.userConfirmBuild("card-1", "harry");
		// two wires into one port, no cycle: the structural refusal fires with its own message
		core.model.FlowDocument fanned = new core.model.FlowDocument(doc.name(), doc.version(),
				doc.nodes(), List.of(new Wire("import-1", "b"), new Wire("b", "a"),
						new Wire("import-1", "a")),
				doc.seed(), doc.provenance(), doc.threadId(), doc.confirmHistory());
		engine.applyEdit(fanned, "user");
		// the edit lands the gate at IDLE: the gate walk restarts before materialize
		engine.propose(engine.document(), "card-2", "harry");
		engine.userConfirmBuild("card-2", "harry");
		GateValidationException e = assertThrows(GateValidationException.class,
				() -> engine.materialize("harry"), "two wires into one port is refused");
		assertTrue(e.getMessage().contains("a port accepts one"),
				"the refusal names fan-in: " + e.getMessage());
	}
}
