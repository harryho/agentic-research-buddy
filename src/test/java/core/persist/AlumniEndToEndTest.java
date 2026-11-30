package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.FlowEngine;
import core.engine.GateState;
import core.engine.RunConfig;
import core.model.FlowDocument;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The alumni journey in one test: the real legacy corpus flow imports as the ancestor drew
 * it - a six-node linear chain with its gates, labels and equation - and runs green with the
 * ancestor's statistics on disk. The numbers are pinned to R's own lm() on the corpus
 * alumni1.txt (School, StudentFacultyRatio, AlumniGivingRate): adj.r.squared 0.5413965,
 * r.squared 0.551154, slope p 1.544232e-09. Nothing is invented here; everything is the
 * corpus's own data and the legacy file's own gates (>0.50 adjusted r2, <0.10 p-values).
 */
class AlumniEndToEndTest {

	@TempDir
	Path workDir;

	private static final String SR = "SR_1231512216828";
	private static final String OLS = "OLS_1229788284281";
	private static final String R_SQUARE = "R-square_1229788286343";
	private static final String P_VALUE = "P-value_1229788288187";
	private static final String STD = "STD_1229788290937";
	private static final String IMD = "IMD_1229788277312";

	@Test
	void importedAlumniChainRunsGreenWithTheAncestorsStatistics() throws Exception {
		Files.copy(Path.of("src/test/resources/legacy/alumni1.txt"), workDir.resolve("alumni1.txt"),
				StandardCopyOption.REPLACE_EXISTING);
		RmlsImportAdapter.Imported imported = RmlsImportAdapter.importFlow(
				Path.of("src/test/resources/legacy/alumni.rmls"));
		FlowDocument doc = imported.document();

		// the chain imports verbatim: six nodes, the five legacy wires, real node names
		assertEquals(6, doc.nodes().size(), "all six cells became nodes");
		assertEquals(5, doc.wires().size(), "the legacy chain wires import verbatim");
		var types = doc.nodes().stream().map(n -> n.type()).toList();
		assertTrue(types.contains("equation"), "SR maps to the equation kind");
		assertTrue(types.contains("explanation-standard"), "STD maps to the standard report");
		assertFalse(types.contains("legacy-note"), "every cell maps to a real kind");
		Map<String, String> labels = new java.util.HashMap<>();
		doc.nodes().forEach(n -> labels.put(n.id(), String.valueOf(n.params().get("label"))));
		assertEquals("Importing Data", labels.get(IMD), "the legacy cell names survive");
		assertEquals("SR", labels.get(SR));
		assertEquals("OLSE", labels.get(OLS));
		assertEquals("R-square", labels.get(R_SQUARE));
		assertEquals("P-value", labels.get(P_VALUE));
		assertEquals("STD", labels.get(STD));
		assertTrue(doc.wires().stream().anyMatch(w -> w.from().equals(SR) && w.to().equals(OLS)),
				"SR -> OLSE is the legacy wire");
		assertTrue(doc.wires().stream().anyMatch(w -> w.from().equals(IMD) && w.to().equals(SR)),
				"Importing Data -> SR is the legacy wire");

		// the legacy gates and formula carry over, each named in the warnings
		assertTrue(imported.warnings().stream().anyMatch(w -> w.contains("legacy gate '>0.50'")),
				"the adjusted-r2 gate is named");
		assertTrue(imported.warnings().stream().anyMatch(w -> w.contains("legacy gate '<0.10'")),
				"the p-value gate is named");
		assertTrue(imported.warnings().stream()
				.anyMatch(w -> w.contains("inherited its formula from equation node '" + SR + "'")),
				"the formula inheritance is named: " + imported.warnings());
		assertTrue(imported.warnings().stream()
				.anyMatch(w -> w.contains("alumni1.txt") && w.contains("must exist")),
				"the dataset warning names the file the workspace must carry");
		nodeParams(doc, R_SQUARE, "gate", ">0.50");
		nodeParams(doc, R_SQUARE, "statistic", "adjusted-r2");
		nodeParams(doc, P_VALUE, "gate", "<0.10");
		nodeParams(doc, P_VALUE, "statistic", "p-values");

		// no remediation: the import is the ancestor's flow, fully parametrized
		FlowEngine engine = new FlowEngine(RunConfig.seeded(11L).workDir(workDir));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "harry");
		engine.userConfirmBuild("card-1", "harry");
		engine.materialize("harry");
		engine.userConfirmRun("harry");
		engine.startRun("harry").future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(GateState.COMPLETED, engine.gateState(), "the imported alumni chain runs green");

		// the ancestor's statistics, pinned to R's lm() on the same data and formula
		TableLike r2 = TableLike.read(workDir.resolve("r-square.csv"));
		assertEquals(0.5511540, r2.value("r2"), 1e-6, "plain r2 of AlumniGivingRate ~ StudentFacultyRatio");
		assertEquals(0.5413965, r2.value("adjusted_r2"), 1e-6, "R's summary(lm)$adj.r.squared");
		assertEquals(8.9108624, r2.value("rmse"), 1e-6, "root mean squared residual");
		assertEquals(1.0, r2.value("gate_pass"), 1e-9, "adjusted r2 passes the legacy >0.50 gate");
		assertEquals(0.5, r2.value("gate_limit"), 1e-9, "the gate bound is carried over");

		TableLike pv = TableLike.read(workDir.resolve("p-value.csv"));
		assertTrue(pv.value("max_p_value") < 0.10, "the coefficient p-values pass the legacy <0.10 gate");
		assertEquals(1.0, pv.value("gate_pass"), 1e-9);
		assertTrue(Files.exists(workDir.resolve("pvalues.csv")), "the coefficient p-values land on disk");
		String pvalues = Files.readString(workDir.resolve("pvalues.csv"));
		assertTrue(pvalues.contains("term") && pvalues.contains("p_value"),
				"the p-values artifact carries term and p_value: " + pvalues);
		assertTrue(pvalues.contains("StudentFacultyRatio"), "the slope is reported by name");
		double slopeP = slopePValue(pvalues);
		assertEquals(1.544232e-09, slopeP, 1.544232e-09 * 0.01, "R's Pr(>|t|) for the slope");

		// the standard report is the ancestor's STD cell, in our workspace form
		String report = Files.readString(workDir.resolve("standard-report.md"));
		assertTrue(report.contains("Coefficient table"), "the report carries the coefficient table");
		assertTrue(report.contains("Significance statements"), "and the significance statements");
		assertTrue(report.contains("AlumniGivingRate ~ StudentFacultyRatio"), "the formula is named");

		assertTrue(Files.exists(workDir.resolve("coefficients.csv")), "the OLS coefficient artifact lands");

		List<core.engine.RunEvent> replay = engine.runLogReplay();
		assertTrue(replay.size() >= 4, "the run log replays the ordered events: " + replay.size());
		for (int i = 1; i < replay.size(); i++) {
			assertTrue(replay.get(i).seq() > replay.get(i - 1).seq(), "seq is strictly ordered");
		}
	}

	private static void nodeParams(FlowDocument doc, String id, String key, String expected) {
		var node = doc.nodes().stream().filter(n -> n.id().equals(id)).findFirst().orElseThrow();
		assertEquals(expected, String.valueOf(node.params().get(key)), id + " carries " + key);
	}

	private static double slopePValue(String pvaluesCsv) {
		for (String line : pvaluesCsv.split("\\R")) {
			if (line.startsWith("StudentFacultyRatio,")) {
				String[] parts = line.split(",");
				return Double.parseDouble(parts[parts.length - 1]);
			}
		}
		throw new AssertionError("slope row missing from pvalues.csv: " + pvaluesCsv);
	}

	/** Minimal metric/value CSV reader so the test speaks the artifact's own columns. */
	private static final class TableLike {
		private final Map<String, Double> rows;

		private TableLike(Map<String, Double> rows) {
			this.rows = rows;
		}

		static TableLike read(Path file) throws Exception {
			Map<String, Double> rows = new java.util.HashMap<>();
			List<String> lines = Files.readAllLines(file);
			for (String line : lines.subList(1, lines.size())) {
				String[] parts = line.split(",");
				rows.put(parts[0], Double.parseDouble(parts[1]));
			}
			return new TableLike(rows);
		}

		double value(String metric) {
			Double v = rows.get(metric);
			if (v == null) {
				throw new AssertionError("metric missing: " + metric + " in " + rows);
			}
			return v;
		}
	}
}
