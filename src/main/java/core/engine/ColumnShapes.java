package core.engine;

import core.model.FlowDocument;
import core.model.Node;
import core.model.Wire;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Static column-shape inference over the wire graph: what columns each node's output table
 * carries, derived without executing anything. Eval nodes must see their actual/predicted
 * columns in the wired upstream shape - bad wiring fails at the gate, not mid-run. The
 * header of an import dataset is read at validate time; when a dataset is missing the shape
 * is unknown, checks degrade silently, and the dataset surfaces as a run-time node error -
 * never a build-time refusal. Model nodes add the predicted column; OLS
 * moves its coefficient summary to the run workspace and passes the data through.
 */
public final class ColumnShapes {

	private ColumnShapes() {
	}

	/**
	 * The declared output contract for a node type - static, no execution. The digest's
	 * composition data: what a node adds (kind passthrough keeps upstream columns; replace
	 * swaps them), and which columns it requires of its upstream.
	 */
	public record OutputContract(String kind, List<String> adds, List<String> requires) {
	}

	public static OutputContract contract(String type) {
		return switch (type) {
			case "import-csv" -> new OutputContract("dataset", List.of(), List.of());
			case "ols-regression" -> new OutputContract("passthrough", List.of("predicted"), List.of());
			case "random-forest", "knn-classify", "svm-classify", "boosted-regression" ->
				new OutputContract("passthrough", List.of("predicted"), List.of());
			case "prepare" -> new OutputContract("passthrough", List.of(), List.of());
			case "eval-regression", "eval-classification", "explanation-model" ->
				new OutputContract("passthrough", List.of(), List.of("predicted"));
			default -> new OutputContract("passthrough", List.of(), List.of());
		};
	}

	public static List<String> violations(FlowDocument doc, core.registry.NodeRegistry registry, Path workDir) {
		List<String> violations = new ArrayList<>();
		Map<String, String> feeder = new HashMap<>();
		for (Wire wire : doc.wires()) {
			feeder.put(wire.to(), wire.from());
		}
		Map<String, Set<String>> shapes = new HashMap<>();

		Map<String, Set<String>> unknown = new HashMap<>();
		for (Node node : Scheduler.executionOrder(doc)) {
			Set<String> upstream = feeder.containsKey(node.id())
					? shapes.get(feeder.get(node.id()))
					: Set.of();
			boolean known = upstream != null;
			Set<String> out = known ? new TreeSet<>(upstream) : null;
			switch (node.type()) {
				case "import-csv" -> {
					String path = String.valueOf(node.params().getOrDefault("path", ""));
					Path csv = workDir.resolve(path);
					if (!Files.exists(csv)) {
						out = null;
					} else {
						out = new TreeSet<>();
						out.addAll(header(csv, String.valueOf(
								node.params().getOrDefault("separator", ","))));
					}
				}
				case "ols-regression" -> {
					// passthrough like the other model nodes: upstream columns survive, predicted is added
					if (known) {
						out.add("predicted");
					}
				}
				case "random-forest", "knn-classify", "svm-classify", "boosted-regression" -> {
					if (known) {
						out.add("predicted");
					}
				}
				case "prepare" -> {
					// the modelling frame: the target and the feature columns are kept
					if (known) {
						List<String> missing = new ArrayList<>();
						String target = String.valueOf(node.params().getOrDefault("target", ""));
						if (!target.isEmpty() && !upstream.contains(target)) {
							missing.add(target);
						}
						for (String feature : core.engine.nodes.NodeData.features(String.valueOf(
								node.params().getOrDefault("features", "")))) {
							if (!upstream.contains(feature)) {
								missing.add(feature);
							}
						}
						for (String encoded : core.engine.nodes.NodeData.features(String.valueOf(
								node.params().getOrDefault("encode", "")))) {
							if (!upstream.contains(encoded)) {
								missing.add(encoded);
							}
						}
						if (!missing.isEmpty()) {
							violations.add(node.type() + " node '" + node.id()
									+ "': upstream table lacks column(s): " + String.join(", ", missing));
						}
					}
				}
				case "eval-regression", "eval-classification", "explanation-model" -> {
					if (known) {
						String actual = String.valueOf(node.params().getOrDefault("actual", ""));
						List<String> missing = new ArrayList<>();
						if (!upstream.contains(actual)) {
							missing.add(actual);
						}
						if (!upstream.contains("predicted")) {
							missing.add("predicted");
						}
						for (String feature : core.engine.nodes.NodeData.features(String.valueOf(
								node.params().getOrDefault("features", "")))) {
							if (!upstream.contains(feature)) {
								missing.add(feature);
							}
						}
						if (!missing.isEmpty()) {
							violations.add(node.type() + " node '" + node.id()
									+ "': upstream table lacks column(s): " + String.join(", ", missing));
						}
					}
					// evaluations annotate the rows and thread them along
				}
				case "equation", "explanation-standard" -> {
					if (known) {
						String dependent = String.valueOf(node.params().getOrDefault("dependent", ""));
						List<String> missing = new ArrayList<>();
						if (!upstream.contains(dependent)) {
							missing.add(dependent);
						}
						for (String column : core.engine.nodes.NodeData.features(String.valueOf(
								node.params().getOrDefault("independent", "")))) {
							if (!upstream.contains(column)) {
								missing.add(column);
							}
						}
						if (!missing.isEmpty()) {
							violations.add(node.type() + " node '" + node.id()
									+ "': upstream table lacks column(s): " + String.join(", ", missing));
						}
					}
				}
				default -> {
					// pass-through: clean, plots, prediction table, and registered extensions
				}
			}
			shapes.put(node.id(), out);
		}
		return violations;
	}

	private static List<String> header(Path csv, String separator) {
		try {
			String first = Files.readAllLines(csv).get(0);
			char sep = core.engine.nodes.ImportCsvNode.separatorChar(
					separator == null || separator.isBlank() ? "," : separator);
			List<String> columns = new ArrayList<>();
			for (String column : first.split(java.util.regex.Pattern.quote(String.valueOf(sep)))) {
				String name = column.trim();
				if (name.startsWith("\"") && name.endsWith("\"") && name.length() >= 2) {
					// quoted CSV headers carry their quotes in the raw first line
					name = name.substring(1, name.length() - 1);
				}
				columns.add(name);
			}
			return columns;
		} catch (Exception e) {
			throw new IllegalStateException("cannot read dataset header: " + csv, e);
		}
	}
}
