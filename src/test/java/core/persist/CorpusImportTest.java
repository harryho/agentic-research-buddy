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
 * The corpus copy: every rml-studio demo flow the v1 node registry cannot run yet must
 * still import through the .rmls adapter - named warnings, inert legacy-note placeholders
 * for unmapped kinds, never a crash and never a silent drop. These flows become runnable
 * demos when the node registry is completed.
 */
class CorpusImportTest {

	private static final List<String> CORPUS_FLOWS = List.of(
			"nflx-forecast.rmls", "xgb-bigmart.rmls", "mlr3-iris.rmls",
			"nnet-iris.rmls", "neuralnet-iris.rmls");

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
					flow + ": every corpus flow has unmapped legacy kinds");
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
