package core.persist;

import core.model.FlowDocument;
import core.model.Node;
import core.model.Wire;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The legacy writer: the inverse of the import adapter. It writes the ancestor's graph
 * format — the same cells, edges and attributes the importer reads — so a flow can leave
 * this studio in a shape the ancestor studio understands.
 *
 * <p>The JSON package stays the store of record; this is compatibility, never format
 * identity. A node kind the legacy graph cannot express is refused by name, never
 * silently dropped or quietly degraded into a placeholder.
 */
public final class RmlsExportAdapter {

	/** Legacy node key per registry kind, with the attributes that kind needs. */
	private static final Map<String, LegacyNode> LEGACY_NODES = new LinkedHashMap<>();

	private record LegacyNode(String key, Map<String, String> attributes) {
	}

	static {
		LEGACY_NODES.put("import-csv", new LegacyNode("dataModel.importData",
				Map.of("ATTR_DATA_MODEL_LOCATION", "path", "ATTR_DATA_MODEL_SEPERATION", "separator")));
		LEGACY_NODES.put("equation", new LegacyNode("equation.sr",
				Map.of("ATTR_EQUATION_DEP_VAR", "dependent", "ATTR_EQUATION_INDEP_VAR", "independent")));
		LEGACY_NODES.put("ols-regression", new LegacyNode("estimation.ols",
				Map.of("DEPENDENT", "target", "INDEPENDENT", "features")));
		LEGACY_NODES.put("eval-regression", new LegacyNode("evaluation.rsquare",
				Map.of("ATTR_EVAL_REF_VAR", "actual", "ATTR_EVAL_PRED", "predicted",
						"ATTR_EVALUATION_LOG_FUNCTION", "gate")));
		LEGACY_NODES.put("eval-classification", new LegacyNode("evaluation.accuracy",
				Map.of("ATTR_EVAL_REF_VAR", "actual", "ATTR_EVAL_PRED", "predicted",
						"ATTR_EVALUATION_LOG_FUNCTION", "gate")));
		LEGACY_NODES.put("explanation-standard", new LegacyNode("explanation.std",
				Map.of("ATTR_EQUATION_DEP_VAR", "dependent", "ATTR_EQUATION_INDEP_VAR", "independent")));
	}

	private RmlsExportAdapter() {
	}

	/** The registry kinds the legacy graph can express. */
	public static Set<String> exportableKinds() {
		return Set.copyOf(LEGACY_NODES.keySet());
	}

	/**
	 * Writes the flow as a legacy graph. A kind the legacy graph cannot express is
	 * refused by name, so nothing is dropped without the human hearing about it.
	 */
	public static void export(FlowDocument document, Path file) throws IOException {
		Set<String> unsupported = new LinkedHashSet<>();
		for (Node node : document.nodes()) {
			if (!LEGACY_NODES.containsKey(node.type())) {
				unsupported.add(node.type());
			}
		}
		if (!unsupported.isEmpty()) {
			throw new IllegalArgumentException("the legacy graph cannot express "
					+ String.join(", ", unsupported) + " - export refused rather than dropped");
		}
		StringBuilder xml = new StringBuilder();
		xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
		xml.append("<java version=\"1.5.0_06\" class=\"java.beans.XMLDecoder\">\n");
		xml.append(" <object class=\"org.jgraph.graph.GraphLayoutCache\">\n");
		xml.append("  <object class=\"com.rm.app.graph.RMModel\"/>\n");
		xml.append("  <object class=\"org.jgraph.graph.DefaultCellViewFactory\"/>\n");
		xml.append("  <boolean>true</boolean>\n");
		xml.append("  <void id=\"HashSet0\" property=\"visibleSet\">\n");
		xml.append("   <void method=\"add\">\n");
		int edgeIndex = 0;
		for (Wire wire : document.wires()) {
			xml.append("    <object id=\"RMGraphEdge").append(edgeIndex++)
					.append("\" class=\"com.rm.app.graph.RMGraphEdge\">\n");
			xml.append("     <void property=\"sourceId\">\n      <string>").append(escape(wire.from()))
					.append("</string>\n     </void>\n");
			xml.append("     <void property=\"targetId\">\n      <string>").append(escape(wire.to()))
					.append("</string>\n     </void>\n");
			xml.append("    </object>\n");
		}
		xml.append("   </void>\n");
		xml.append("  </void>\n");
		for (Node node : document.nodes()) {
			xml.append("  <object class=\"com.rm.app.graph.RMGraphCell\">\n");
			xml.append("   <void property=\"id\">\n    <string>").append(escape(node.id()))
					.append("</string>\n   </void>\n");
			xml.append("   <void property=\"key\">\n    <string>").append(escape(legacyKey(node)))
					.append("</string>\n   </void>\n");
			xml.append("   <void property=\"attributes\">\n");
			for (Map.Entry<String, String> attribute : LEGACY_NODES.get(node.type()).attributes()
					.entrySet()) {
				String value = attributeValue(node, attribute.getValue());
				if (value == null || value.isBlank()) {
					continue;
				}
				xml.append("    <void method=\"put\">\n     <string>").append(escape(attribute.getKey()))
						.append("</string>\n");
				xml.append("     <object class=\"com.rm.app.graph.Attribute\">\n");
				xml.append("      <void property=\"name\">\n       <string>").append(escape(attribute.getKey()))
						.append("</string>\n      </void>\n");
				xml.append("      <void property=\"type\">\n       <string>textfield</string>\n      </void>\n");
				xml.append("      <void property=\"value\">\n       <string>").append(escape(value))
						.append("</string>\n      </void>\n");
				xml.append("     </object>\n");
				xml.append("    </void>\n");
			}
			xml.append("   </void>\n");
			xml.append("  </object>\n");
		}
		xml.append(" </object>\n");
		xml.append("</java>\n");
		Files.createDirectories(file.toAbsolutePath().getParent());
		Files.writeString(file, xml.toString(), StandardCharsets.UTF_8);
	}

	private static String attributeValue(Node node, String param) {
		Object value = node.params().get(param);
		return value == null ? null : String.valueOf(value);
	}

	/**
	 * The legacy key of a node. The two evaluation kinds are separate legacy nodes, so the
	 * statistic decides which one is written — otherwise a p-value evaluation would come
	 * back as an adjusted-R² one.
	 */
	private static String legacyKey(Node node) {
		if ("eval-regression".equals(node.type())) {
			Object statistic = node.params().get("statistic");
			return "p-values".equals(String.valueOf(statistic)) ? "evaluation.pvalue"
					: "evaluation.rsquare";
		}
		return LEGACY_NODES.get(node.type()).key();
	}

	private static String escape(String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
				.replace("\"", "&quot;");
	}

	/** The legacy keys the exporter writes, for the tests and the runbook. */
	public static List<String> legacyKeys() {
		return new ArrayList<>(LEGACY_NODES.values().stream().map(LegacyNode::key).distinct().toList());
	}
}
