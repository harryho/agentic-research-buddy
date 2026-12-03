package core.persist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.Node;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The corpus copy: the rml-studio demo flows the registry cannot run yet still import
 * through the .rmls adapter - named warnings, inert legacy-note placeholders for unmapped
 * kinds, never a crash and never a silent drop. The boosted and learner chains import
 * fully mapped.
 */
class CorpusImportTest {

	private static final List<String> CORPUS_FLOWS = List.of(
			"nflx-forecast.rmls", "nnet-iris.rmls", "neuralnet-iris.rmls");

	@TempDir
	Path workDir;

	private Path resource(String name) throws Exception {
		Path file = workDir.resolve(name);
		try (InputStream in = CorpusImportTest.class
				.getResourceAsStream("/legacy/corpus/flows/" + name)) {
			if (in == null) {
				throw new IllegalStateException("corpus flow missing: " + name);
			}
			Files.copy(in, file);
		}
		return file;
	}

	private InputStream data(String name) {
		InputStream in = CorpusImportTest.class
				.getResourceAsStream("/legacy/corpus/data/" + name);
		if (in == null) {
			throw new IllegalStateException("corpus dataset missing: " + name);
		}
		return in;
	}

	@Test
	void everyCorpusFlowImportsWithNamedWarningsAndPlaceholders() throws Exception {
		for (String flow : CORPUS_FLOWS) {
			RmlsImportAdapter.Imported imported = RmlsImportAdapter.importFlow(resource(flow));
			List<Node> placeholders = imported.document().nodes().stream()
					.filter(n -> n.type().equals("legacy-note")).toList();
			assertFalse(placeholders.isEmpty(),
					flow + ": every unconverted corpus flow has unmapped legacy kinds");
			for (Node placeholder : placeholders) {
				Object rawKey = placeholder.params().get("legacyKey");
				assertTrue(rawKey instanceof String s && !s.isBlank(),
						flow + ": each placeholder keeps its legacy key");
				String key = (String) rawKey;
				assertTrue(imported.warnings().stream().anyMatch(w -> w.contains(key)),
						flow + ": a warning names the placeholder key " + key);
			}
		}
	}

	@Test
	void theBoostedChainImportsFullyMapped() throws Exception {
		RmlsImportAdapter.Imported imported =
				RmlsImportAdapter.importFlow(resource("xgb-bigmart.rmls"));
		var doc = imported.document();
		assertTrue(doc.nodes().stream().noneMatch(n -> n.type().equals("legacy-note")),
				"the boosted chain maps completely: " + doc.nodes().stream()
						.map(n -> n.type()).toList());
		var byType = new java.util.LinkedHashMap<String, Node>();
		for (Node node : doc.nodes()) {
			byType.put(node.type(), node);
		}
		assertEquals("import-csv", byType.get("import-csv").type());
		Node prepare = byType.get("prepare");
		assertEquals("Item_Outlet_Sales", prepare.params().get("target"));
		assertEquals("xgb_features", prepare.params().get("features"));
		Node model = byType.get("boosted-regression");
		assertEquals("Item_Outlet_Sales", model.params().get("target"));
		assertEquals("42", model.params().get("seed"));
		assertEquals("0.01", model.params().get("eta"));
		Node eval = byType.get("eval-regression");
		assertEquals("rmse", eval.params().get("statistic"));
		assertEquals("<1200", eval.params().get("gate"));
		assertEquals("Item_Outlet_Sales", eval.params().get("actual"));
		assertTrue(imported.warnings().stream().anyMatch(w -> w.contains("tree depth 6")),
				"the unrepresentable tree depth is named, not dropped");
		assertTrue(imported.warnings().stream()
				.anyMatch(w -> w.contains("legacy gate '<1200'")),
				"the legacy gate's carry-over is named");
		assertEquals(3, doc.wires().size(), "the legacy four-cell chain keeps its three wires");
	}

	@Test
	void theLearnerChainImportsFullyMapped() throws Exception {
		RmlsImportAdapter.Imported imported =
				RmlsImportAdapter.importFlow(resource("mlr3-iris.rmls"));
		var doc = imported.document();
		assertTrue(doc.nodes().stream().noneMatch(n -> n.type().equals("legacy-note")),
				"the learner chain maps completely: " + doc.nodes().stream()
						.map(n -> n.type()).toList());
		var byType = new java.util.LinkedHashMap<String, Node>();
		for (Node node : doc.nodes()) {
			byType.put(node.type(), node);
		}
		Node svm = byType.get("svm-classify");
		assertEquals("Species", svm.params().get("target"),
				"the legacy target travels onto the SVM");
		Node eval = byType.get("eval-classification");
		assertEquals(">0.9", eval.params().get("gate"), "the legacy accuracy gate travels");
		assertEquals("Species", eval.params().get("actual"));
		Node explanation = byType.get("explanation-model");
		assertEquals("Species", explanation.params().get("actual"));
		assertEquals("mlr3_pred", explanation.params().get("predicted"),
				"the imported prediction name is kept until the conversion rewires it");
		assertTrue(imported.warnings().stream()
				.anyMatch(w -> w.contains("learner 'classif.svm'")),
				"the learner the mapping used is named");
		assertTrue(imported.warnings().stream()
				.anyMatch(w -> w.contains("decision-surface plot")),
				"the legacy plot is named as not carried");
		assertTrue(imported.warnings().stream()
				.anyMatch(w -> w.contains("no feature list") || w.contains("carries no target")
						|| w.contains("carries no feature")),
				"the missing feature list is named, not invented");
	}

	@Test
	void corpusDatasetsAreByteCopiesWithTheirHeaders() throws Exception {
		try (BufferedReader nflx = new BufferedReader(
				new InputStreamReader(data("NFLX.csv"), StandardCharsets.UTF_8))) {
			assertEquals("Date,Open,High,Low,Close,Adj Close,Volume", nflx.readLine(),
					"NFLX.csv keeps its price-series header");
		}
		try (BufferedReader iris = new BufferedReader(
				new InputStreamReader(data("iris.csv"), StandardCharsets.UTF_8))) {
			assertEquals("\"Sepal.Length\",\"Sepal.Width\",\"Petal.Length\",\"Petal.Width\",\"Species\"",
					iris.readLine(), "iris.csv keeps its quoted R-style header");
		}
		for (String name : List.of("abalone.data", "synth4.csv", "BigMart/Train.csv")) {
			try (InputStream in = data(name)) {
				assertTrue(in.read() != -1, name + " is present and non-empty");
			}
		}
	}
}
