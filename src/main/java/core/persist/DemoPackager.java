package core.persist;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts the human's rml-studio corpus flows into shipped demo content. The corpus is
 * the read-only source; each flow imports through the same adapter the app uses, gets
 * its warned remediation (the estimation formula and the evaluation columns from the
 * dataset's real headers), and lands as a demo resource beside the three archetypes.
 * Runs green against its own dataset before anything is written.
 */
public final class DemoPackager {

	private record Spec(String out, String source, String dataResource, String dataFile,
			String target, String features, String actual) {
	}

	private static final List<Spec> SPECS = List.of(
			new Spec("alumni", "alumni.rmls", "alumni1.txt", "alumni1.txt",
					"AlumniGivingRate", "StudentFacultyRatio", "AlumniGivingRate"),
			new Spec("audit", "Audit.rmls", "Audit.txt", "Audit.txt",
					"Finished", "Delay,Public,Quality", "Finished"),
			new Spec("enquirer", "Enquirer.rmls", "Enquirer.txt", "Enquirer.txt",
					"% Passed", "Median Income,% Free Lunch", "% Passed"),
			new Spec("x4capital", "X4capital.rmls", "X4capital.txt", "X4capital.txt",
					"P", "MC,IC,SoC", "P"));

	private record CaseSpec(String out, String source, String target, String features,
			String actual) {
	}

	/** The sketch's case-study tree names, derived from the audit and enquirer chains. */
	private static final List<CaseSpec> CASES = List.of(
			new CaseSpec("audit-enrol", "Audit.rmls", "Finished", "Delay,Public,Quality", "Finished"),
			new CaseSpec("audit-grad", "Audit.rmls", "Delay", "Finished,Quality", "Delay"),
			new CaseSpec("enquiry-trend", "Enquirer.rmls", "% Passed", "Median Income,% Free Lunch",
					"% Passed"));

	private static final Path CORPUS = Path.of("../rml-studio/demo/flows");
	private static final Path CORPUS_DATA = Path.of("../rml-studio/demo/data");
	private static final Path OUT = Path.of("src/main/resources/demo");

	private DemoPackager() {
	}

	public static void main(String[] args) throws Exception {
		Files.createDirectories(OUT.resolve("data"));
		Files.createDirectories(OUT.resolve("case"));
		for (Spec spec : SPECS) {
			packageFlow(spec);
		}
		for (CaseSpec spec : CASES) {
			packageCase(spec);
		}
	}

	private static void packageFlow(Spec spec) throws Exception {
		RmlsImportAdapter.Imported imported = RmlsImportAdapter.importFlow(CORPUS.resolve(spec.source()));
		core.model.FlowDocument doc = imported.document();
		String ols = doc.nodes().stream().filter(n -> n.type().equals("ols-regression"))
				.map(core.model.Node::id).findFirst().orElseThrow();
		doc = core.model.FlowEdits.setParameter(doc, ols, "target", spec.target());
		doc = core.model.FlowEdits.setParameter(doc, ols, "features", spec.features());
		for (core.model.Node node : doc.nodes()) {
			if (node.type().equals("eval-regression")) {
				doc = core.model.FlowEdits.setParameter(doc, node.id(), "actual", spec.actual());
				doc = core.model.FlowEdits.setParameter(doc, node.id(), "predicted", "predicted");
			}
		}
		List<String> importWarnings = new java.util.ArrayList<>(imported.warnings());
		doc = convertPlaceholdersAway(doc, importWarnings);
		doc = new core.model.FlowDocument(spec.out(), 1, doc.nodes(), doc.wires(), doc.seed(),
				new core.model.Provenance("demo", "buddy", "2026-11-29T00:00:00Z"),
				"thread-" + spec.out(), doc.confirmHistory());

		// run-green proof on the real dataset before anything ships
		Path workspace = Files.createTempDirectory("demo-pack-" + spec.out());
		Files.copy(CORPUS_DATA.resolve(spec.dataResource()), workspace.resolve(spec.dataFile()),
				StandardCopyOption.REPLACE_EXISTING);
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(5L).workDir(workspace));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "buddy");
		engine.userConfirmBuild("card-1", "buddy");
		engine.materialize("buddy");
		engine.userConfirmRun("buddy");
		engine.startRun("buddy").future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		if (engine.gateState() != core.engine.GateState.COMPLETED) {
			throw new IllegalStateException(spec.out() + " did not run green: " + engine.gateState()
					+ " log=" + engine.runLogReplay());
		}
		if (!Files.exists(workspace.resolve("coefficients.csv"))) {
			throw new IllegalStateException(spec.out() + " produced no coefficient artifact");
		}

		Files.writeString(OUT.resolve(spec.out() + ".flow.json"), doc.toJson());
		Files.writeString(OUT.resolve(spec.out() + ".thread.md"), threadFor(spec));
		Files.copy(CORPUS_DATA.resolve(spec.dataResource()), OUT.resolve("data").resolve(spec.dataFile()),
				StandardCopyOption.REPLACE_EXISTING);
		System.out.println(spec.out() + ": shipped (import warnings: "
				+ imported.warnings().size() + ", run COMPLETED)");
	}

	/**
	 * Legacy placeholder nodes have no registry equivalent yet, so they convert away: each
	 * terminal-most placeholder hands its upstream to its downstream wires, keeping the
	 * data chain intact. The import warnings keep the record of what was converted.
	 */
	private static core.model.FlowDocument convertPlaceholdersAway(core.model.FlowDocument doc,
			List<String> warnings) {
		Map<String, String> types = new LinkedHashMap<>();
		for (core.model.Node node : doc.nodes()) {
			types.put(node.id(), node.type());
		}
		boolean changed = true;
		while (changed) {
			changed = false;
			for (core.model.Node node : doc.nodes()) {
				if (!types.get(node.id()).equals("legacy-note")) {
					continue;
				}
				String id = node.id();
				boolean hasLegacyDownstream = doc.wires().stream().anyMatch(w ->
						w.from().equals(id) && types.getOrDefault(w.to(), "").equals("legacy-note"));
				if (hasLegacyDownstream) {
					continue;
				}
				String upstream = doc.wires().stream().filter(w -> w.to().equals(id))
						.map(core.model.Wire::from).findFirst().orElse(null);
				List<core.model.Wire> rewired = new java.util.ArrayList<>();
				for (core.model.Wire wire : doc.wires()) {
					if (wire.from().equals(id)) {
						if (upstream != null) {
							rewired.add(new core.model.Wire(upstream, wire.to()));
						}
					} else if (!wire.to().equals(id)) {
						rewired.add(wire);
					}
				}
				List<core.model.Node> nodes = doc.nodes().stream()
						.filter(n -> !n.id().equals(id)).toList();
				doc = new core.model.FlowDocument(doc.name(), doc.version(), nodes,
						List.copyOf(rewired), doc.seed(), doc.provenance(), doc.threadId(),
						doc.confirmHistory());
				warnings.add("legacy placeholder '" + id + "' converted away; the data chain "
						+ "carries on without it");
				changed = true;
				break;
			}
		}
		return doc;
	}

	private static void packageCase(CaseSpec spec) throws Exception {
		RmlsImportAdapter.Imported imported = RmlsImportAdapter.importFlow(CORPUS.resolve(spec.source()));
		core.model.FlowDocument doc = imported.document();
		String ols = doc.nodes().stream().filter(n -> n.type().equals("ols-regression"))
				.map(core.model.Node::id).findFirst().orElseThrow();
		doc = core.model.FlowEdits.setParameter(doc, ols, "target", spec.target());
		doc = core.model.FlowEdits.setParameter(doc, ols, "features", spec.features());
		for (core.model.Node node : doc.nodes()) {
			if (node.type().equals("eval-regression")) {
				doc = core.model.FlowEdits.setParameter(doc, node.id(), "actual", spec.actual());
				doc = core.model.FlowEdits.setParameter(doc, node.id(), "predicted", "predicted");
			}
		}
		List<String> importWarnings = new java.util.ArrayList<>(imported.warnings());
		doc = convertPlaceholdersAway(doc, importWarnings);
		doc = new core.model.FlowDocument(spec.out(), 1, doc.nodes(), doc.wires(), doc.seed(),
				new core.model.Provenance("demo", "buddy", "2026-11-29T00:00:00Z"),
				"thread-" + spec.out(), doc.confirmHistory());
		Path workspace = Files.createTempDirectory("demo-case-" + spec.out());
		String dataFile = doc.nodes().stream()
				.filter(n -> n.type().equals("import-csv"))
				.map(n -> String.valueOf(n.params().get("path")))
				.findFirst().orElseThrow();
		Files.copy(CORPUS_DATA.resolve(dataFile), workspace.resolve(dataFile),
				StandardCopyOption.REPLACE_EXISTING);
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(6L).workDir(workspace));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "buddy");
		engine.userConfirmBuild("card-1", "buddy");
		engine.materialize("buddy");
		engine.userConfirmRun("buddy");
		engine.startRun("buddy").future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		if (engine.gateState() != core.engine.GateState.COMPLETED) {
			throw new IllegalStateException(spec.out() + " case study did not run green: "
					+ engine.gateState());
		}
		Files.writeString(OUT.resolve("case").resolve(spec.out() + ".flow.json"), doc.toJson());
		Files.writeString(OUT.resolve("case").resolve(spec.out() + ".thread.md"),
				"# thread-" + spec.out() + "\n\n- 2026-11-29T09:00:00Z **harry**\n"
						+ "The case study as the sketch sketches it: fit the chain and keep the "
						+ "coefficient summary.\n\n- 2026-11-29T09:01:00Z **buddy**\n"
						+ "Runs green on the real " + dataFile + " columns.\n");
		System.out.println(spec.out() + ": case study shipped (run COMPLETED)");
	}

	private static String threadFor(Spec spec) {
		return switch (spec.out()) {
			case "alumni" -> """
					# thread-alumni

					- 2026-11-24T10:00:00Z **harry**
					Does alumni giving track student-faculty ratio across schools?

					- 2026-11-24T10:01:00Z **buddy**
					Imported your legacy alumni flow; the evaluation chain rewires onto the
					OLS node and runs on the real 48-school table.

					- 2026-11-24T10:02:00Z **harry**
					Run it and keep the coefficient summary.
					""";
			case "audit" -> """
					# thread-audit

					- 2026-11-24T10:00:00Z **harry**
					Which audit factors drive completion? Fit the legacy audit chain.

					- 2026-11-24T10:01:00Z **buddy**
					The import maps the estimation node onto OLS over delay, public
					ownership, and quality; evaluations consume the fitted values.

					- 2026-11-24T10:02:00Z **harry**
					Confirmed - run it and keep the coefficient summary.
					""";
			case "enquirer" -> """
					# thread-enquirer

					- 2026-11-24T10:00:00Z **harry**
					Do income and lunch assistance explain school pass rates?

					- 2026-11-24T10:01:00Z **buddy**
					Your enquirer chain imports cleanly: OLS over median income and free
					lunch against pass rate, evaluations on the fitted values.

					- 2026-11-24T10:02:00Z **harry**
					Run it and keep the coefficient summary.
					""";
			default -> """
					# thread-x4capital

					- 2026-11-24T10:00:00Z **harry**
					What moves capital P in the X4 set?

					- 2026-11-24T10:01:00Z **buddy**
					The legacy chain imports: OLS over MC, IC, and SoC against P, with the
					evaluation nodes fed from the fitted values.

					- 2026-11-24T10:02:00Z **harry**
					Run it and keep the coefficient summary.
					""";
		};
	}
}
