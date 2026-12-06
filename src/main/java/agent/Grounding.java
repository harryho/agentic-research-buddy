package agent;

import core.engine.FlowEngine;
import core.engine.RunEvent;
import core.model.FlowDocument;
import core.model.RequirementThread;
import core.registry.NodeDescriptor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Grounding assembly: the five evidence sources the agent composes from, in a fixed
 * retention order - requirement thread, registry digest (with output columns and
 * seed-awareness), dataset schemas with sample rows leading, run-log tail, exemplars last.
 * Fixed char budget, deterministic content: the same inputs assemble byte-for-byte the same
 * grounding, and every source carries a citable id.
 */
public final class Grounding {

	public record Source(String id, String text) {
	}

	public record Assembled(String text, List<Source> sources) {
	}

	private Grounding() {
	}

	/** Includes sources in their given (priority) order under the budget; overflow is dropped. */
	public static Assembled assemble(int charBudget, List<Source> orderedSources) {
		StringBuilder text = new StringBuilder();
		List<Source> included = new ArrayList<>();
		int used = 0;
		for (Source source : orderedSources) {
			String block = "[" + source.id() + "] " + source.text();
			if (used + block.length() > charBudget) {
				break;
			}
			text.append(block).append("\n\n");
			included.add(source);
			used += block.length() + 2;
		}
		return new Assembled(text.toString(), List.copyOf(included));
	}

	public static List<Source> threadSources(RequirementThread thread) {
		List<Source> sources = new ArrayList<>();
		List<RequirementThread.Entry> entries = thread.entries();
		for (int i = 0; i < entries.size(); i++) {
			sources.add(new Source("thread:" + i, entries.get(i).author() + ": " + entries.get(i).text()));
		}
		return sources;
	}

	/** Per-type digest entries: typed params, seed-awareness, output columns, requirements. */
	public static List<Source> digestSources(FlowEngine engine) {
		List<Source> sources = new ArrayList<>();
		for (NodeDescriptor d : engine.registryView().descriptors()) {
			core.engine.ColumnShapes.OutputContract contract = core.engine.ColumnShapes.contract(d.type());
			StringBuilder text = new StringBuilder();
			text.append(d.purpose());
			text.append(" | family: ").append(d.family());
			text.append(" | inputs: ").append(d.inputs()).append(", outputs: ").append(d.outputs());
			text.append(" | seedAware: ").append(d.seedAware());
			text.append(" | outputColumns kind: ").append(contract.kind());
			text.append(" | adds: ").append(contract.adds());
			text.append(" | requires: ").append(contract.requires());
			sources.add(new Source("digest:" + d.type(), text.toString()));
			for (core.registry.ParamSpec p : d.params()) {
				sources.add(new Source("digest:" + d.type() + ":param:" + p.name(),
						p.type() + (p.required() ? " required" : " optional") + " - " + p.constraint()));
			}
		}
		return sources;
	}

	/** Sample rows first (the concrete evidence), then one citable entry per column. */
	public static List<Source> schemaSources(Path workDir, List<String> paths) {
		List<Source> sources = new ArrayList<>();
		for (String path : paths) {
			Path csv;
			try {
				csv = core.persist.Names.safeRelative(workDir, path);
			} catch (IllegalArgumentException e) {
				sources.add(new Source("schema:" + path + ":refused",
						"path refused by the workspace gate; no schema evidence"));
				continue;
			}
			if (!Files.exists(csv)) {
				continue;
			}
			try {
				List<String> lines = Files.readAllLines(csv);
				if (lines.isEmpty()) {
					continue;
				}
				List<String> columns = new ArrayList<>();
				for (String column : lines.get(0).split(",")) {
					columns.add(column.trim());
				}
				List<String> rows = lines.subList(1, Math.min(lines.size(), 4));
				sources.add(new Source("schema:" + path + ":rows", String.join(" ; ", rows)));
				for (String column : columns) {
					sources.add(new Source("schema:" + path + ":" + column, "column " + column));
				}
			} catch (Exception e) {
				sources.add(new Source("schema:" + path + ":error", "unreadable: " + e.getMessage()));
			}
		}
		return sources;
	}

	/** The newest events, bounded, newest last. */
	public static List<Source> logTailSources(List<RunEvent> events, int tail) {
		List<RunEvent> newest = events.subList(Math.max(0, events.size() - tail), events.size());
		List<Source> sources = new ArrayList<>();
		for (RunEvent event : newest) {
			String text = event.level() + " " + event.type()
					+ (event.nodeId().isEmpty() ? "" : " @" + event.nodeId())
					+ (event.message().isEmpty() ? "" : ": " + event.message());
			sources.add(new Source("log:" + event.seq(), text));
		}
		return sources;
	}

	/** The shipped demo flows as composition exemplars - always lowest retention priority. */
	public static List<Source> exemplars() {
		List<Source> sources = new ArrayList<>();
		Map<String, String> patterns = new LinkedHashMap<>();
		patterns.put("regression", "import-csv -> clean-drop-missing -> random-forest -> eval-regression "
				+ "-> residuals-plot -> prediction-table (scatter fan-out for the raw columns)");
		patterns.put("classification", "import-csv -> clean-drop-missing -> knn-classify or svm-classify "
				+ "-> eval-classification -> prediction-table");
		patterns.put("coefficients", "import-csv -> clean-drop-missing -> ols-regression "
				+ "(passes the rows through and adds the predicted column, so an evaluation can "
				+ "follow it) -> eval-regression -> prediction-table; the coefficient summary "
				+ "lands as a workspace artifact");
		for (Map.Entry<String, String> e : patterns.entrySet()) {
			sources.add(new Source("exemplar:" + e.getKey(), e.getValue()));
		}
		return sources;
	}

	/** Convenience: the full five-source order for an open flow. */
	public static List<Source> assembleOrder(FlowEngine engine, RequirementThread thread, Path workDir,
			List<String> datasetPaths, List<RunEvent> logTail) {
		return assembleOrder(engine, thread, workDir, datasetPaths, logTail, List.of());
	}

	/**
	 * The full order, with what the human attached: the thread, then the attachments (the
	 * flow and the node the question is about), then the registry digest, the dataset
	 * schemas, the run-log tail and the exemplars.
	 */
	public static List<Source> assembleOrder(FlowEngine engine, RequirementThread thread, Path workDir,
			List<String> datasetPaths, List<RunEvent> logTail, List<Source> attached) {
		List<Source> ordered = new ArrayList<>();
		ordered.addAll(threadSources(thread));
		ordered.addAll(attached);
		ordered.addAll(digestSources(engine));
		ordered.addAll(schemaSources(workDir, datasetPaths));
		ordered.addAll(logTailSources(logTail, 20));
		ordered.addAll(runArtifactSources(workDir));
		ordered.addAll(exemplars());
		ordered.add(flowSchemaSource());
		return ordered;
	}

	/**
	 * The flow-JSON contract a build answer must follow, with the alumni chain as the
	 * worked example: the model answers with ONE json code block holding the complete
	 * flow document; the studio validates it against the registry and the dataset
	 * headers, and stages it as one card.
	 */
	public static Source flowSchemaSource() {
		String tab = "\\t";
		String text = "flow-json-schema: to create or change a flow, answer with ONE fenced"
				+ " ```json code block holding the complete flow document. Shape:\n"
				+ "{\"name\": \"short-flow-name\",\n"
				+ " \"nodes\": [ {\"id\": \"your-node-id\", \"type\": \"<registry kind>\","
				+ " \"params\": { ...kind parameters... } } ],\n"
				+ " \"wires\": [ {\"from\": \"<upstream node id>\", \"to\": \"<downstream node id>\"} ] }\n"
				+ "Rules: ids are unique; every wire names node ids present in nodes; kinds and their"
				+ " required parameters come from the registry digest; import paths are workspace-relative"
				+ " file names; after a model node the engine adds the \"predicted\" column.\n"
				+ "Worked example (the alumni chain):\n"
				+ "```json\n"
				+ "{\"name\": \"alumni\", \"nodes\": [\n"
				+ " {\"id\": \"import-1\", \"type\": \"import-csv\", \"params\": {\"path\": \"alumni1.txt\", \"separator\": \"" + tab + "\"}},\n"
				+ " {\"id\": \"eq-1\", \"type\": \"equation\", \"params\": {\"dependent\": \"AlumniGivingRate\", \"independent\": \"StudentFacultyRatio\"}},\n"
				+ " {\"id\": \"ols-1\", \"type\": \"ols-regression\", \"params\": {\"target\": \"AlumniGivingRate\", \"features\": \"StudentFacultyRatio\"}},\n"
				+ " {\"id\": \"r2-1\", \"type\": \"eval-regression\", \"params\": {\"actual\": \"AlumniGivingRate\", \"predicted\": \"predicted\", \"statistic\": \"adjusted-r2\", \"features\": \"StudentFacultyRatio\"}},\n"
				+ " {\"id\": \"p-1\", \"type\": \"eval-regression\", \"params\": {\"actual\": \"AlumniGivingRate\", \"predicted\": \"predicted\", \"statistic\": \"p-values\", \"features\": \"StudentFacultyRatio\"}},\n"
				+ " {\"id\": \"std-1\", \"type\": \"explanation-standard\", \"params\": {\"dependent\": \"AlumniGivingRate\", \"independent\": \"StudentFacultyRatio\"}} ],\n"
				+ " \"wires\": [ {\"from\": \"import-1\", \"to\": \"eq-1\"}, {\"from\": \"eq-1\", \"to\": \"ols-1\"},"
				+ " {\"from\": \"ols-1\", \"to\": \"r2-1\"}, {\"from\": \"r2-1\", \"to\": \"p-1\"}, {\"from\": \"p-1\", \"to\": \"std-1\"} ] }\n"
				+ "```";
		return new Source("schema:flow-json", text);
	}

	/**
	 * The newest run's metric artifacts as a citable source: a CSV in the workspace root
	 * that the studio did not install as a dataset is a run artifact, newest first, and
	 * its rows join the grounding so the conversation can interpret what the run produced.
	 */
	public static List<Source> runArtifactSources(Path workDir) {
		Path newest = null;
		try (java.util.stream.Stream<Path> files = java.nio.file.Files.list(workDir)) {
			newest = files.filter(java.nio.file.Files::isRegularFile)
					.filter(p -> p.getFileName().toString().toLowerCase(java.util.Locale.ROOT)
							.endsWith(".csv"))
					.filter(p -> !core.persist.Library.isShippedDataset(
							p.getFileName().toString()))
					.sorted(java.util.Comparator.<java.nio.file.Path>comparingLong(
							p -> p.toFile().lastModified()).reversed())
					.findFirst().orElse(null);
		} catch (IOException quiet) {
			return List.of();
		}
		if (newest == null) {
			return List.of();
		}
		try {
			List<String> rows = java.nio.file.Files.readAllLines(newest);
			String name = newest.getFileName().toString();
			int keep = Math.min(rows.size(), 24);
			return List.of(new Source("run-artifact:" + name,
					"run artifact " + name + " (" + rows.size() + " rows):\n"
							+ String.join("\n", rows.subList(0, keep))));
		} catch (IOException unreadable) {
			return List.of();
		}
	}

	/** The attached flows' content: every node with its parameters, and the wires. */
	public static List<Source> flowSources(java.util.Map<String, core.model.FlowDocument> attached) {
		List<Source> sources = new ArrayList<>();
		for (java.util.Map.Entry<String, core.model.FlowDocument> entry : attached.entrySet()) {
			core.model.FlowDocument flow = entry.getValue();
			StringBuilder text = new StringBuilder("flow ").append(entry.getKey()).append(":");
			for (core.model.Node node : flow.nodes()) {
				text.append("\n  node ").append(node.id()).append(" (").append(node.type())
						.append("): ").append(node.params());
			}
			for (core.model.Wire wire : flow.wires()) {
				text.append("\n  wire ").append(wire.from()).append(" -> ").append(wire.to());
			}
			sources.add(new Source("flow:" + entry.getKey(), text.toString()));
		}
		return sources;
	}

	/** The node a question is about: its type and its parameters, citable like any source. */
	public static List<Source> nodeSource(String nodeId, core.model.Node node) {
		if (node == null) {
			return List.of();
		}
		return List.of(new Source("node:" + nodeId, "node " + node.id() + " (" + node.type()
				+ "): " + node.params()));
	}
}
