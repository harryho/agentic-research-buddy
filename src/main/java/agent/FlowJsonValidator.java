package agent;

import core.engine.ColumnShapes;
import core.model.FlowDocument;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.NodeRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Validates the flow JSON a model produced - the same checks the studio's own paths
 * apply - before it is staged as a card: parseable, unique node ids, kinds in the
 * registry, required parameters present, and column shapes composing across the wires.
 * The returned document carries the studio's defaults (version, seed, provenance) so the
 * model only supplies what it can know: the nodes, the wires, and their parameters.
 */
public final class FlowJsonValidator {

	public record Result(List<String> errors, FlowDocument document) {

		public boolean ok() {
			return errors.isEmpty();
		}
	}

	private FlowJsonValidator() {
	}

	/**
	 * Validates the raw JSON text against the registry and the dataset headers in the
	 * workspace. Returns every error at once, so the model can fix them all in one round.
	 */
	public static Result validate(String json, NodeRegistry registry, Path workDir) {
		List<String> errors = new ArrayList<>();
		Map<String, Object> root;
		try {
			root = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json,
					new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
		} catch (Exception e) {
			return new Result(List.of("the answer is not valid JSON: " + e.getMessage()), null);
		}
		if (!(root.get("nodes") instanceof List<?> nodes) || nodes.isEmpty()) {
			errors.add("the document needs a non-empty \"nodes\" array");
			return new Result(errors, null);
		}

		List<Node> builtNodes = new ArrayList<>();
		java.util.Set<String> ids = new java.util.LinkedHashSet<>();
		int index = 0;
		for (Object raw : nodes) {
			index++;
			if (!(raw instanceof Map<?, ?> nodeJson)) {
				errors.add("node " + index + " is not an object");
				continue;
			}
			String id = text(nodeJson.get("id"));
			String type = text(nodeJson.get("type"));
			if (id.isEmpty()) {
				errors.add("node " + index + " is missing \"id\"");
				continue;
			}
			if (!ids.add(id)) {
				errors.add("duplicate node id \"" + id + "\"");
				continue;
			}
			NodeDescriptor descriptor = type.isEmpty() ? null : registry.descriptors().stream()
					.filter(d -> d.type().equals(type)).findFirst().orElse(null);
			if (descriptor == null) {
				errors.add("node \"" + id + "\" has unknown kind \"" + type
						+ "\" - use a kind from the registry digest");
				continue;
			}
			Map<String, Object> params = new LinkedHashMap<>();
			if (nodeJson.get("params") instanceof Map<?, ?> rawParams) {
				for (Map.Entry<?, ?> entry : rawParams.entrySet()) {
					params.put(String.valueOf(entry.getKey()), entry.getValue());
				}
			}
			normalizeSeparator(params);
			for (var spec : descriptor.params()) {
				if (spec.required() && !params.containsKey(spec.name())) {
					errors.add("node \"" + id + "\" (" + type + ") needs the required parameter \""
							+ spec.name() + "\"");
				}
			}
			builtNodes.add(new Node(id, type, params));
		}

		List<core.model.Wire> wires = new ArrayList<>();
		if (root.get("wires") instanceof List<?> rawWires) {
			for (Object raw : rawWires) {
				if (!(raw instanceof Map<?, ?> wireJson)) {
					errors.add("a wire is not an object");
					continue;
				}
				String from = text(wireJson.get("from"));
				String to = text(wireJson.get("to"));
				if (from.isEmpty() || to.isEmpty()) {
					errors.add("a wire is missing \"from\" or \"to\"");
					continue;
				}
				boolean knownFrom = builtNodes.stream().anyMatch(n -> n.id().equals(from));
				boolean knownTo = builtNodes.stream().anyMatch(n -> n.id().equals(to));
				if (!knownFrom || !knownTo) {
					errors.add("wire \"" + from + "\" -> \"" + to + "\" references a node that "
							+ "is not in the nodes array");
					continue;
				}
				wires.add(new core.model.Wire(from, to));
			}
		}

		if (!errors.isEmpty()) {
			return new Result(errors, null);
		}

		String name = text(root.get("name"));
		if (name.isEmpty()) {
			name = "agent-flow";
		}
		FlowDocument document = new FlowDocument(name, 1, builtNodes, wires, 7L,
				new core.model.Provenance("agent", "agent", java.time.Instant.now().toString()),
				"thread-scratch", List.of());

		// the column shapes must compose across the wires, against the real dataset headers
		for (String violation : ColumnShapes.violations(document, registry, workDir)) {
			errors.add(violation);
		}
		if (!errors.isEmpty()) {
			return new Result(errors, null);
		}
		return new Result(List.of(), document);
	}

	private static String text(Object value) {
		return value == null ? "" : String.valueOf(value).trim();
	}

	/**
	 * A JSON-decoded tab separator arrives as the one control character; the studio's
	 * convention is the two-character "\t" (what the shipped flows persist), so the
	 * document is normalized before validation and staging.
	 */
	private static void normalizeSeparator(Map<String, Object> params) {
		Object separator = params.get("separator");
		if (separator != null && "\t".equals(separator)) {
			params.put("separator", "\\t");
		}
	}
}
