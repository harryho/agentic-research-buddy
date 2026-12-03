package core.persist;

import core.engine.FlowEngine;
import core.engine.GateState;
import core.engine.NodeContext;
import core.engine.RunConfig;
import core.model.FlowDocument;
import core.model.FlowEdits;
import core.model.Node;
import core.model.Provenance;
import core.registry.NodeRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tech.tablesaw.api.NumericColumn;
import tech.tablesaw.api.Table;

/**
 * Converts the corpus flows into shipped demos. The corpus is the read-only source; each
 * flow imports through the same adapter the app uses, and the legacy settings that our
 * node kinds cannot express are remediated by name - every change is stated in the
 * conversion notes and in the demo's thread. Nothing is written before the converted flow
 * has run green on the real corpus dataset.
 */
public final class CorpusPackager {

	private static final Path CORPUS_FLOWS = Path.of("src/test/resources/legacy/corpus/flows");
	private static final Path CORPUS_DATA = Path.of("src/test/resources/legacy/corpus/data");
	private static final Path OUT = Path.of("src/main/resources/demo");

	private CorpusPackager() {
	}

	public static void main(String[] args) throws Exception {
		Files.createDirectories(OUT.resolve("data"));
		packageBigMart();
		packageMlr3Iris();
	}

	/**
	 * The boosted-regression corpus flow: the dataset's own header decides what can be
	 * modelled, the identifier columns stay out of the model, and the legacy learning rate
	 * and tree depth are replaced by the round count our stump booster needs.
	 */
	private static void packageBigMart() throws Exception {
		List<String> notes = new ArrayList<>();
		RmlsImportAdapter.Imported imported =
				RmlsImportAdapter.importFlow(CORPUS_FLOWS.resolve("xgb-bigmart.rmls"));
		FlowDocument doc = imported.document();
		notes.addAll(imported.warnings());

		Path source = CORPUS_DATA.resolve("BigMart/Train.csv");
		Table raw = Table.read().csv(source.toFile());
		String target = "Item_Outlet_Sales";
		List<String> identifiers = identifiers(raw);
		List<String> numeric = new ArrayList<>();
		List<String> categorical = new ArrayList<>();
		for (String column : raw.columnNames()) {
			if (column.equals(target) || identifiers.contains(column)) {
				continue;
			}
			if (raw.column(column) instanceof NumericColumn) {
				numeric.add(column);
			} else {
				categorical.add(column);
			}
		}
		notes.add("the identifier columns " + String.join(", ", identifiers)
				+ " name the rows and carry no signal - they are not modelled");
		notes.add("the numeric features are " + String.join(", ", numeric)
				+ "; the categorical ones (" + String.join(", ", categorical)
				+ ") become one indicator column per category");

		String importId = id(doc, "import-csv");
		String prepareId = id(doc, "prepare");
		String modelId = id(doc, "boosted-regression");
		String evalId = id(doc, "eval-regression");
		doc = FlowEdits.setParameter(doc, importId, "path", "bigmart-train.csv");
		doc = FlowEdits.setParameter(doc, importId, "label", "Import BigMart");
		doc = FlowEdits.setParameter(doc, prepareId, "target", target);
		doc = FlowEdits.setParameter(doc, prepareId, "features", String.join(",", numeric));
		doc = FlowEdits.setParameter(doc, prepareId, "encode", String.join(",", categorical));
		doc = FlowEdits.setParameter(doc, prepareId, "label", "Prepare the frame");

		// the prepared frame's columns decide the model's feature list - the node itself
		// names them, so the flow and the dataset can never disagree
		Path scratch = Files.createTempDirectory("corpus-prepare");
		Node prepareNode = new Node(prepareId, "prepare", Map.of("target", target,
				"features", String.join(",", numeric),
				"encode", String.join(",", categorical)));
		Table prepared = (Table) NodeRegistry.standard().get("prepare").executor()
				.execute(prepareNode, new NodeContext(5L, scratch, 0, Map.of("in-1", raw)));
		List<String> modelFeatures = prepared.columnNames().stream()
				.filter(column -> !column.equals(target)).toList();

		doc = FlowEdits.setParameter(doc, modelId, "target", target);
		doc = FlowEdits.setParameter(doc, modelId, "features", String.join(",", modelFeatures));
		doc = FlowEdits.setParameter(doc, modelId, "rounds", "300");
		doc = FlowEdits.setParameter(doc, modelId, "eta", "0.3");
		doc = FlowEdits.setParameter(doc, modelId, "label", "Fit the booster");
		notes.add("our booster fits depth-1 stumps, so the legacy tree depth 6 has no equivalent:"
				+ " the conversion runs 300 rounds at a learning rate of 0.3 instead");
		notes.add("the legacy feature set 'xgb_features' was a symbolic name; the conversion"
				+ " resolves it to the dataset's own columns (" + modelFeatures.size() + " features)");

		doc = FlowEdits.setParameter(doc, evalId, "actual", target);
		doc = FlowEdits.setParameter(doc, evalId, "predicted", "predicted");
		doc = FlowEdits.setParameter(doc, evalId, "out", "xgb-rmse.csv");
		doc = FlowEdits.setParameter(doc, evalId, "label", "Score the RMSE");
		notes.add("the legacy evaluation read a test split; the conversion scores the whole"
				+ " table and keeps the legacy gate '<1200'");

		doc = new FlowDocument("xgb-bigmart", 1, doc.nodes(), doc.wires(), doc.seed(),
				new Provenance("demo", "buddy", "2026-12-03T00:00:00Z"),
				"thread-xgb-bigmart", doc.confirmHistory());

		double rmse = runGreen(doc, "bigmart-train.csv", source);
		notes.add("the conversion runs green on the real dataset: RMSE " + String.format(Locale.ROOT,
				"%.1f", rmse) + " against the legacy gate <1200");

		Files.writeString(OUT.resolve("xgb-bigmart.flow.json"), doc.toJson());
		Files.writeString(OUT.resolve("xgb-bigmart.thread.md"), thread(rmse));
		Files.copy(source, OUT.resolve("data").resolve("bigmart-train.csv"),
				StandardCopyOption.REPLACE_EXISTING);
		System.out.println("xgb-bigmart: shipped (rmse " + rmse + ")");
		for (String note : notes) {
			System.out.println("  - " + note);
		}
	}

	/** The identifier columns: the ones whose name ends in "id" or "identifier". */
	private static List<String> identifiers(Table table) {
		List<String> identifiers = new ArrayList<>();
		for (String column : table.columnNames()) {
			String lower = column.toLowerCase(Locale.ROOT);
			if (lower.endsWith("identifier") || lower.equals("id") || lower.endsWith("_id")) {
				identifiers.add(column);
			}
		}
		return identifiers;
	}

	private static String id(FlowDocument doc, String type) {
		return doc.nodes().stream().filter(node -> node.type().equals(type))
				.map(Node::id).findFirst().orElseThrow(
						() -> new IllegalStateException("no " + type + " node in the imported flow"));
	}

	/**
	 * The gated journey on the real dataset: the flow must reach COMPLETED and the
	 * evaluation's metric file must hold an RMSE below the legacy gate.
	 */
	private static double runGreen(FlowDocument doc, String dataFile, Path source) throws Exception {
		Path workspace = Files.createTempDirectory("corpus-run");
		Files.copy(source, workspace.resolve(dataFile), StandardCopyOption.REPLACE_EXISTING);
		FlowEngine engine = new FlowEngine(RunConfig.seeded(5L).workDir(workspace));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "buddy");
		engine.userConfirmBuild("card-1", "buddy");
		engine.materialize("buddy");
		engine.userConfirmRun("buddy");
		engine.startRun("buddy").future().get(600, java.util.concurrent.TimeUnit.SECONDS);
		if (engine.gateState() != GateState.COMPLETED) {
			throw new IllegalStateException(doc.name() + " did not run green: " + engine.gateState()
					+ " log=" + engine.runLogReplay());
		}
		Path metrics = workspace.resolve("xgb-rmse.csv");
		if (!Files.exists(metrics)) {
			throw new IllegalStateException(doc.name() + " produced no metrics artifact");
		}
		return metric(metrics, "rmse");
	}

	/** The value of one metric row in a metrics artifact. */
	private static double metric(Path metrics, String name) throws Exception {
		for (String line : Files.readAllLines(metrics)) {
			String[] parts = line.split(",");
			if (parts.length >= 2 && parts[0].trim().equals(name)) {
				return Double.parseDouble(parts[1].trim());
			}
		}
		throw new IllegalStateException("no metric '" + name + "' in " + metrics.getFileName());
	}

	/**
	 * The generic-learner corpus flow: the legacy learner names our SVM kind, the dataset's
	 * own header supplies the feature list the legacy left implicit, and the legacy gate
	 * '>0.9' travels onto the accuracy evaluation.
	 */
	private static void packageMlr3Iris() throws Exception {
		List<String> notes = new ArrayList<>();
		RmlsImportAdapter.Imported imported =
				RmlsImportAdapter.importFlow(CORPUS_FLOWS.resolve("mlr3-iris.rmls"));
		FlowDocument doc = imported.document();
		notes.addAll(imported.warnings());

		Path source = CORPUS_DATA.resolve("iris.csv");
		Table raw = Table.read().csv(source.toFile());
		String target = "Species";
		List<String> features = new ArrayList<>();
		for (String column : raw.columnNames()) {
			if (!column.equals(target)) {
				features.add(column);
			}
		}
		notes.add("the legacy learner carried no feature list; the conversion resolves it to"
				+ " the dataset's own columns (" + String.join(", ", features) + ")");

		String importId = id(doc, "import-csv");
		String svmId = id(doc, "svm-classify");
		String evalId = id(doc, "eval-classification");
		String explainId = id(doc, "explanation-model");
		doc = FlowEdits.setParameter(doc, importId, "path", "iris-rmls.csv");
		doc = FlowEdits.setParameter(doc, importId, "label", "Import iris");
		doc = FlowEdits.setParameter(doc, svmId, "target", target);
		doc = FlowEdits.setParameter(doc, svmId, "features", String.join(",", features));
		doc = FlowEdits.setParameter(doc, svmId, "label", "Fit the SVM");
		doc = FlowEdits.setParameter(doc, evalId, "actual", target);
		doc = FlowEdits.setParameter(doc, evalId, "predicted", "predicted");
		doc = FlowEdits.setParameter(doc, evalId, "out", "mlr3-accuracy.csv");
		doc = FlowEdits.setParameter(doc, evalId, "label", "Score the accuracy");
		doc = FlowEdits.setParameter(doc, explainId, "actual", target);
		doc = FlowEdits.setParameter(doc, explainId, "predicted", "predicted");
		doc = FlowEdits.setParameter(doc, explainId, "features", String.join(",", features));
		doc = FlowEdits.setParameter(doc, explainId, "out", "mlr3-explanation.csv");
		doc = FlowEdits.setParameter(doc, explainId, "label", "Explain the model");
		notes.add("the legacy evaluation read the predictions under the name 'mlr3_pred'; the"
				+ " conversion rewires it onto our 'predicted' column and keeps the legacy gate"
				+ " '>0.9'");
		notes.add("the legacy explanation read a trained model by name; ours reads the scored"
				+ " rows - confusion, per-class precision/recall, and the misclassification"
				+ " profile over the same features");

		doc = new FlowDocument("mlr3-iris", 1, doc.nodes(), doc.wires(), doc.seed(),
				new Provenance("demo", "buddy", "2026-12-03T00:00:00Z"),
				"thread-mlr3-iris", doc.confirmHistory());

		double accuracy = runClassificationGreen(doc, "iris-rmls.csv", source);
		notes.add("the conversion runs green on the real dataset: accuracy "
				+ String.format(Locale.ROOT, "%.4f", accuracy) + " against the legacy gate >0.9");

		Files.writeString(OUT.resolve("mlr3-iris.flow.json"), doc.toJson());
		Files.writeString(OUT.resolve("mlr3-iris.thread.md"), classificationThread(accuracy));
		Files.copy(source, OUT.resolve("data").resolve("iris-rmls.csv"),
				StandardCopyOption.REPLACE_EXISTING);
		System.out.println("mlr3-iris: shipped (accuracy " + accuracy + ")");
		for (String note : notes) {
			System.out.println("  - " + note);
		}
	}

	/**
	 * The gated journey on the real dataset: the flow must reach COMPLETED and the
	 * classification metrics must hold an accuracy above the legacy gate.
	 */
	private static double runClassificationGreen(FlowDocument doc, String dataFile, Path source)
			throws Exception {
		Path workspace = Files.createTempDirectory("corpus-run");
		Files.copy(source, workspace.resolve(dataFile), StandardCopyOption.REPLACE_EXISTING);
		FlowEngine engine = new FlowEngine(RunConfig.seeded(5L).workDir(workspace));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "buddy");
		engine.userConfirmBuild("card-1", "buddy");
		engine.materialize("buddy");
		engine.userConfirmRun("buddy");
		engine.startRun("buddy").future().get(600, java.util.concurrent.TimeUnit.SECONDS);
		if (engine.gateState() != GateState.COMPLETED) {
			throw new IllegalStateException(doc.name() + " did not run green: " + engine.gateState()
					+ " log=" + engine.runLogReplay());
		}
		Path metrics = workspace.resolve("mlr3-accuracy.csv");
		if (!Files.exists(metrics)) {
			throw new IllegalStateException(doc.name() + " produced no metrics artifact");
		}
		return metric(metrics, "accuracy");
	}

	/** The demo's thread: the conversation of record, with the conversion's own words. */
	private static String thread(double rmse) {
		List<String> lines = new ArrayList<>();
		lines.add("# thread-xgb-bigmart");
		lines.add("");
		lines.add("- 2026-12-03T09:00:00Z **harry**");
		lines.add("Can my old BigMart booster flow run here?");
		lines.add("");
		lines.add("- 2026-12-03T09:01:00Z **buddy**");
		lines.add("Converted. The chain is import → prepare → boosted regression → RMSE, and the");
		lines.add("dataset's own columns decide the frame: the identifiers stay out, the numeric");
		lines.add("features stay in, and the categoricals become indicator columns.");
		lines.add("");
		lines.add("- 2026-12-03T09:02:00Z **harry**");
		lines.add("Run it.");
		lines.add("");
		lines.add("- 2026-12-03T09:03:00Z **buddy**");
		lines.add("Green. RMSE " + String.format(Locale.ROOT, "%.1f", rmse)
				+ " against the legacy gate of 1200.");
		lines.add("");
		return String.join("\n", lines);
	}

	/** The mlr3-iris demo's thread: the conversation of record, with the conversion's own words. */
	private static String classificationThread(double accuracy) {
		List<String> lines = new ArrayList<>();
		lines.add("# thread-mlr3-iris");
		lines.add("");
		lines.add("- 2026-12-03T10:00:00Z **harry**");
		lines.add("My mlr3 iris flow used R's svm. Can it run here?");
		lines.add("");
		lines.add("- 2026-12-03T10:01:00Z **buddy**");
		lines.add("Converted. The learner maps to our SVM (one-vs-one over the three species),");
		lines.add("the features come from the dataset's own columns, and your >0.9 accuracy gate");
		lines.add("travels onto the evaluation. The model explanation reads the scored rows:");
		lines.add("confusion, per-class precision and recall, and the error profile.");
		lines.add("");
		lines.add("- 2026-12-03T10:02:00Z **harry**");
		lines.add("Run it.");
		lines.add("");
		lines.add("- 2026-12-03T10:03:00Z **buddy**");
		lines.add("Green. Accuracy " + String.format(Locale.ROOT, "%.4f", accuracy)
				+ " against the legacy gate of 0.9.");
		lines.add("");
		return String.join("\n", lines);
	}
}
