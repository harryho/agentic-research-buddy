package core.persist;

import core.engine.NodeContext;
import core.model.FlowDocument;
import core.model.Provenance;
import core.model.Wire;
import core.registry.NodeDescriptor;
import core.registry.NodeRegistry;
import core.registry.ParamSpec;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * The .rmls import slice: legacy flows (Java-beans XML of the ancestor studio's graph)
 * parse with a plain DOM walk - the legacy classes are never instantiated. Nodes whose
 * legacy key maps to a registry equivalent translate through the table below; unmapped
 * keys become inert placeholders that keep the legacy key and are named in warnings -
 * nothing is silently dropped. Edges name their endpoints directly (sourceId/targetId).
 * Export is out of scope; positions are presentation and travel separately from the
 * document content.
 */
public final class RmlsImportAdapter {

	/** legacy key -> registry-equivalent node type (the translation table). */
	private static final Map<String, String> NODE_TYPES = Map.ofEntries(
			Map.entry("dataModel.importData", "import-csv"),
			Map.entry("dataModel.prepare", "prepare"),
			Map.entry("estimation.ols", "ols-regression"),
			Map.entry("model.xgb", "boosted-regression"),
			Map.entry("model.mlr3", "svm-classify"),
			Map.entry("equation.sr", "equation"),
			Map.entry("equation.mr", "equation"),
			Map.entry("evaluation.rsquare", "eval-regression"),
			Map.entry("evaluation.pvalue", "eval-regression"),
			Map.entry("evaluation.xgbrmse", "eval-regression"),
			Map.entry("evaluation.accuracy", "eval-classification"),
			Map.entry("evaluation.confusion", "eval-classification"),
			Map.entry("explanation.std", "explanation-standard"),
			Map.entry("explanation.model", "explanation-model"));

	public record Imported(FlowDocument document, List<String> warnings, Map<String, double[]> positions) {
	}

	private RmlsImportAdapter() {
	}

	/** Registers the inert placeholder type - pure data through the public extension seam. */
	public static synchronized NodeRegistry withPlaceholder(NodeRegistry registry) {
		boolean already = registry.descriptors().stream()
				.anyMatch(d -> d.type().equals("legacy-note"));
		if (!already) {
			registry.register(
					new NodeDescriptor("legacy-note", "legacy",
							"inert placeholder for a legacy node the import could not map",
							List.of(new ParamSpec("legacyKey", "string",
									"the legacy node key kept for reference", false)),
							1, 1, false),
					(core.model.Node node, NodeContext context) -> context.soleInput());
		}
		return registry;
	}

	public static Imported importFlow(Path file) throws IOException {
		Document dom;
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			dom = factory.newDocumentBuilder().parse(file.toFile());
		} catch (Exception e) {
			throw new IOException("not a parseable legacy flow: " + file.getFileName()
					+ " (" + e.getMessage() + ")", e);
		}
		List<String> warnings = new ArrayList<>();
		List<core.model.Node> nodes = new ArrayList<>();
		Map<String, double[]> positions = new LinkedHashMap<>();

		// cells: RMGraphCell objects carry key, id, position, and the ATTR_* parameter map
		NodeList objects = dom.getElementsByTagName("object");
		int legacyIndex = 0;
		for (int i = 0; i < objects.getLength(); i++) {
			Element object = (Element) objects.item(i);
			if (!"com.rm.app.graph.RMGraphCell".equals(object.getAttribute("class"))) {
				continue;
			}
			legacyIndex++;
			String legacyKey = firstPropertyString(object, "key");
			String cellRef = firstPropertyString(object, "id");
			if (cellRef == null || cellRef.isBlank()) {
				cellRef = "legacy-" + legacyIndex;
			}
			String ourType = legacyKey == null ? null : NODE_TYPES.get(legacyKey);
			String nodeId = cellRef;
			Map<String, Object> params = new LinkedHashMap<>();
			if (ourType != null) {
				Map<String, String> attrs = attributeMap(object);
				switch (ourType) {
					case "import-csv" -> {
						String location = resolve(attrs, "Data location", "ATTR_DATA_MODEL_LOCATION");
						if (location == null || location.isBlank()) {
							warnings.add("dataModel.importData (" + cellRef + ") carries no dataset"
									+ " location; set the path before running");
						} else {
							int slash = Math.max(location.lastIndexOf('/'), location.lastIndexOf('\\'));
							params.put("path", slash < 0 ? location : location.substring(slash + 1));
							warnings.add("dataset '" + params.get("path") + "' must exist in the"
									+ " workspace (legacy location: " + location + ")");
						}
						String separation = resolve(attrs, "Separation", "ATTR_DATA_MODEL_SEPERATION");
						if (separation != null && !separation.isBlank() && !",".equals(separation)) {
							params.put("separator", separation);
							warnings.add("dataset separator '" + separation + "' carried over from the"
									+ " legacy separation attribute");
						}
					}
					case "ols-regression" -> {
						String target = resolve(attrs, "Dependent Variable", "DEPENDENT",
								"ATTR_EQUATION_DEP_VAR");
						String features = resolve(attrs, "Independent Variable", "INDEPENDENT",
								"ATTR_EQUATION_INDEP_VAR");
						if (target != null && features != null) {
							params.put("target", target);
							params.put("features", features);
						} else {
							warnings.add("estimation.ols (" + cellRef
									+ ") carries no formula; set target and features before running");
						}
					}
					case "prepare" -> {
						String target = resolve(attrs, "ATTR_PREPARE_TARGET", "Target",
								"Dependent Variable");
						String features = resolve(attrs, "ATTR_PREPARE_FEATURES", "Features",
								"Independent Variable");
						if (target != null && features != null) {
							params.put("target", target);
							params.put("features", features);
						} else {
							warnings.add("dataModel.prepare (" + cellRef + ") carries no target"
									+ " and feature set; set them before running");
						}
						String input = resolve(attrs, "ATTR_PREPARE_INPUT");
						String output = resolve(attrs, "ATTR_PREPARE_OUTPUT");
						if (input != null || output != null) {
							warnings.add("dataModel.prepare (" + cellRef + ") names its datasets '"
									+ input + "' and '" + output + "'; the aliases are not columns -"
									+ " the wire carries the data");
						}
					}
					case "boosted-regression" -> {
						String target = resolve(attrs, "ATTR_XGB_TARGET", "Target",
								"Dependent Variable");
						String features = resolve(attrs, "ATTR_XGB_FEATURES", "Features",
								"Independent Variable");
						if (target != null && features != null) {
							params.put("target", target);
							params.put("features", features);
						} else {
							warnings.add("model.xgb (" + cellRef + ") carries no target and feature"
									+ " set; set them before running");
						}
						String seed = resolve(attrs, "ATTR_XGB_SEED");
						if (seed != null) {
							params.put("seed", seed);
						}
						String eta = resolve(attrs, "ATTR_XGB_ETA");
						if (eta != null) {
							params.put("eta", eta);
							warnings.add("model.xgb (" + cellRef + ") carried its learning rate "
									+ eta + " over");
						}
						String depth = resolve(attrs, "ATTR_XGB_MAX_DEPTH");
						if (depth != null) {
							warnings.add("model.xgb (" + cellRef + ") declares tree depth " + depth
									+ "; our booster fits depth-1 stumps, so the round count carries"
									+ " the fit instead");
						}
						String prepared = resolve(attrs, "ATTR_XGB_PREPARED");
						if (prepared != null) {
							warnings.add("model.xgb (" + cellRef + ") reads the prepared dataset '"
									+ prepared + "'; the alias is not a column - the wire carries"
									+ " the data");
						}
					}
					case "svm-classify" -> {
						String target = resolve(attrs, "ATTR_MLR3_TARGET", "Target",
								"Dependent Variable");
						if (target != null) {
							params.put("target", target);
						} else {
							warnings.add("model.mlr3 (" + cellRef + ") carries no target;"
									+ " set the target before running");
						}
						String features = resolve(attrs, "ATTR_MLR3_FEATURES", "Features",
								"Independent Variable");
						if (features != null) {
							params.put("features", features);
						} else {
							warnings.add("model.mlr3 (" + cellRef + ") carries no feature list;"
									+ " set the features before running");
						}
						String learner = resolve(attrs, "ATTR_MLR3_LEARNER");
						if (learner != null) {
							warnings.add("model.mlr3 (" + cellRef + ") declares learner '" + learner
									+ "'; mapped to our svm-classify");
						}
						String data = resolve(attrs, "ATTR_MLR3_DATA");
						if (data != null) {
							warnings.add("model.mlr3 (" + cellRef + ") reads the dataset '" + data
									+ "'; the alias is not a column - the wire carries the data");
						}
						String prediction = resolve(attrs, "ATTR_MLR3_PREDICTION");
						if (prediction != null) {
							warnings.add("model.mlr3 (" + cellRef + ") named its predictions '"
									+ prediction + "'; our model adds the column 'predicted'");
						}
						String measure = resolve(attrs, "ATTR_MLR3_MEASURE");
						if (measure != null) {
							warnings.add("model.mlr3 (" + cellRef + ") scored with measure '"
									+ measure + "'; the accuracy evaluation carries it");
						}
						String task = resolve(attrs, "ATTR_MLR3_TASK_ID");
						String plotX = resolve(attrs, "ATTR_MLR3_PLOT_X");
						String plotY = resolve(attrs, "ATTR_MLR3_PLOT_Y");
						if (task != null || plotX != null || plotY != null) {
							warnings.add("model.mlr3 (" + cellRef + ") declares task '" + task
									+ "' and a " + plotX + " x " + plotY
									+ " decision-surface plot; the plot is not part of the chain");
						}
					}
					case "explanation-model" -> {
						String actual = resolve(attrs, "ATTR_EVAL_REF_VAR", "Reference variable",
								"Dependent Variable");
						String predicted = resolve(attrs, "ATTR_EVAL_PRED", "Predicted");
						if (actual != null && predicted != null) {
							params.put("actual", actual);
							params.put("predicted", predicted);
						} else {
							warnings.add("explanation.model (" + cellRef + ") lacks its column"
									+ " attributes; set actual and predicted before running");
						}
						String variable = resolve(attrs, "ATTR_MODEL_VAR");
						if (variable != null) {
							warnings.add("explanation.model (" + cellRef + ") names the model '"
									+ variable + "'; the explanation reads the scored rows instead");
						}
						String data = resolve(attrs, "ATTR_EVAL_REF_DATA");
						if (data != null) {
							warnings.add("explanation.model (" + cellRef + ") reads the dataset '"
									+ data + "'; the alias is not a column - the wire carries the data");
						}
					}
					case "eval-regression", "eval-classification" -> {
						String actual = resolve(attrs, "Reference variable", "ATTR_EVAL_REF_VAR",
								"Dependent Variable", "DEPENDENT", "ATTR_EQUATION_DEP_VAR",
								"ATTR_EVALUATION_XGB_TARGET");
						String predicted = resolve(attrs, "Predicted", "ATTR_EVAL_PRED", "PREDICTED",
								"ATTR_EVALUATION_XGB_PRED");
						if (actual != null && predicted != null) {
							params.put("actual", actual);
							params.put("predicted", predicted);
						} else {
							warnings.add(legacyKey + " (" + cellRef + ") lacks its column attributes;"
									+ " set actual and predicted before running");
						}
						String gate = resolve(attrs, "Logic Function", "ATTR_EVALUATION_LOG_FUNCTION");
						if (gate != null && !gate.isBlank()) {
							params.put("gate", gate);
							warnings.add("legacy gate '" + gate + "' (" + cellRef
									+ ") carried over as the evaluation gate");
						}
						String test = resolve(attrs, "ATTR_EVALUATION_XGB_TEST");
						if (test != null) {
							warnings.add("evaluation.xgbrmse (" + cellRef + ") reads the test split '"
									+ test + "'; the split is not carried over - the evaluation runs"
									+ " on the whole table");
						}
						if ("evaluation.rsquare".equals(legacyKey)) {
							params.put("statistic", "adjusted-r2");
						} else if ("evaluation.pvalue".equals(legacyKey)) {
							params.put("statistic", "p-values");
						} else if ("evaluation.xgbrmse".equals(legacyKey)) {
							params.put("statistic", "rmse");
						}
					}
					case "equation", "explanation-standard" -> {
						String dependent = resolve(attrs, "Dependent Variable", "DEPENDENT",
								"ATTR_EQUATION_DEP_VAR");
						String independent = resolve(attrs, "Independent Variable", "INDEPENDENT",
								"ATTR_EQUATION_INDEP_VAR");
						if (dependent != null && independent != null) {
							params.put("dependent", dependent);
							params.put("independent", independent);
						} else {
							warnings.add(legacyKey + " (" + cellRef + ") carries no formula; set"
									+ " dependent and independent before running");
						}
					}
					default -> throw new IllegalStateException("unmapped translation: " + ourType);
				}
			} else {
				ourType = "legacy-note";
				params.put("legacyKey", legacyKey == null ? "unknown" : legacyKey);
				warnings.add("legacy node '" + legacyKey + "' (" + cellRef + ") has no registry"
						+ " equivalent; imported as an inert placeholder");
			}
			String label = firstChildString(object);
			if (label != null && !label.isBlank()) {
				params.put("label", label);
			}
			if (ourType.startsWith("eval-") && !params.containsKey("out")) {
				String base = label != null && !label.isBlank() ? label : cellRef;
				String slug = base.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
						.replaceAll("(^-)|(-$)", "");
				params.put("out", slug + ".csv");
			}
			nodes.add(new core.model.Node(nodeId, ourType, params));
			Element posX = propertyVoid(object, "posX");
			Element posY = propertyVoid(object, "posY");
			if (posX != null && posY != null) {
				try {
					positions.put(nodeId, new double[] {
							Double.parseDouble(text(posX)), Double.parseDouble(text(posY)) });
				} catch (NumberFormatException ignored) {
					// layout is presentation; an unusable position is skipped, not fatal
				}
			}
		}

		// edges: the legacy format names its endpoints directly (sourceId/targetId)
		List<Wire> rawWires = new ArrayList<>();
		Set<String> seenWires = new LinkedHashSet<>();
		for (int i = 0; i < objects.getLength(); i++) {
			Element object = (Element) objects.item(i);
			if (!"com.rm.app.graph.RMGraphEdge".equals(object.getAttribute("class"))) {
				continue;
			}
			String from = firstPropertyString(object, "sourceId");
			String to = firstPropertyString(object, "targetId");
			if (from != null && to != null && seenWires.add(from + "->" + to)) {
				rawWires.add(new Wire(from, to));
			} else if (from == null || to == null) {
				warnings.add("a legacy edge could not be resolved to cells and was skipped");
			}
		}
		List<Wire> wires = keepVerbatim(rawWires, warnings);
		inheritFormula(nodes, wires, warnings);

		if (nodes.isEmpty()) {
			throw new IOException("no legacy cells found in " + file.getFileName());
		}
		String name = file.getFileName() == null ? "imported" : file.getFileName().toString()
				.replaceAll("\\.rmls$", "");
		FlowDocument document = new FlowDocument(name, 1, List.copyOf(nodes), List.copyOf(wires), 42L,
				new Provenance("imported", "legacy:" + file.getFileName(), java.time.Instant.now().toString()),
				"thread-" + name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "-"), List.of());
		return new Imported(document, List.copyOf(warnings), Map.copyOf(positions));
	}

	/**
	 * A legacy equation node declares the model variables; the estimation, evaluations and
	 * explanation of the chain reference them implicitly. The declaration reaches them by
	 * walking upstream over the kept wires, and every inherited value is named in the
	 * warnings - nothing is assumed in silence.
	 */
	private static void inheritFormula(List<core.model.Node> nodes, List<Wire> wires,
			List<String> warnings) {
		Map<String, core.model.Node> byId = new LinkedHashMap<>();
		for (core.model.Node node : nodes) {
			byId.put(node.id(), node);
		}
		for (int i = 0; i < nodes.size(); i++) {
			core.model.Node node = nodes.get(i);
			boolean consumer = node.type().equals("ols-regression")
					|| node.type().equals("eval-regression")
					|| node.type().equals("eval-classification")
					|| node.type().equals("explanation-standard");
			if (!consumer) {
				continue;
			}
			Map<String, Object> params = new LinkedHashMap<>(node.params());
			boolean missing = switch (node.type()) {
				case "ols-regression" -> !params.containsKey("target") || !params.containsKey("features");
				case "explanation-standard" ->
					!params.containsKey("dependent") || !params.containsKey("independent");
				default -> !params.containsKey("actual") || !params.containsKey("predicted");
			};
			if (!missing) {
				continue;
			}
			core.model.Node equation = nearestEquation(node.id(), wires, byId);
			if (equation == null) {
				continue;
			}
			String dependent = String.valueOf(equation.params().get("dependent"));
			String independent = String.valueOf(equation.params().get("independent"));
			if (node.type().equals("ols-regression")) {
				params.putIfAbsent("target", dependent);
				params.putIfAbsent("features", independent);
			} else if (node.type().equals("explanation-standard")) {
				params.putIfAbsent("dependent", dependent);
				params.putIfAbsent("independent", independent);
			} else {
				params.putIfAbsent("actual", dependent);
				params.putIfAbsent("predicted", "predicted");
				params.putIfAbsent("features", independent);
			}
			nodes.set(i, new core.model.Node(node.id(), node.type(), params));
			warnings.add(node.type() + " (" + node.id() + ") inherited its formula from equation node '"
					+ equation.id() + "': " + dependent + " ~ " + independent);
		}
	}

	/** The nearest equation node upstream over the kept wires, following the chain. */
	private static core.model.Node nearestEquation(String start, List<Wire> wires,
			Map<String, core.model.Node> byId) {
		Set<String> visited = new LinkedHashSet<>();
		List<String> frontier = new ArrayList<>(List.of(start));
		while (!frontier.isEmpty()) {
			String current = frontier.remove(0);
			if (!visited.add(current)) {
				continue;
			}
			for (Wire wire : wires) {
				if (!wire.to().equals(current) || visited.contains(wire.from())) {
					continue;
				}
				core.model.Node candidate = byId.get(wire.from());
				if (candidate != null && candidate.params().containsKey("dependent")) {
					return candidate;
				}
				frontier.add(wire.from());
			}
		}
		return null;
	}

	/**
	 * Legacy chains travel as the legacy file wired them: evaluations annotate the rows and
	 * thread them along, so a chain may legally pass through one. Only self-wires, fan-in
	 * (a port accepts one wire) and wires that would close a cycle are dropped - each named
	 * in the warnings, nothing is silent.
	 */
	private static List<Wire> keepVerbatim(List<Wire> rawWires, List<String> warnings) {
		Map<String, String> feeder = new LinkedHashMap<>();
		List<Wire> kept = new ArrayList<>();
		for (Wire wire : rawWires) {
			if (wire.from().equals(wire.to())) {
				warnings.add("legacy edge '" + wire.from() + "' -> '" + wire.to()
						+ "' was dropped: self-wire (recorded here, not silently)");
				continue;
			}
			String holder = feeder.get(wire.to());
			if (holder != null) {
				warnings.add("legacy edge '" + wire.from() + "' -> '" + wire.to()
						+ "' was dropped: fan-in refused, the earlier edge from '" + holder + "' stays");
				continue;
			}
			if (reaches(kept, wire.to(), wire.from())) {
				warnings.add("legacy edge '" + wire.from() + "' -> '" + wire.to()
						+ "' was dropped: it would close a wire cycle (recorded here, not silently)");
				continue;
			}
			feeder.put(wire.to(), wire.from());
			kept.add(wire);
		}
		return kept;
	}

	/** Whether `from` can already reach `to` over the kept wires. */
	private static boolean reaches(List<Wire> wires, String from, String to) {
		Set<String> visited = new LinkedHashSet<>();
		List<String> frontier = new ArrayList<>(List.of(from));
		while (!frontier.isEmpty()) {
			String current = frontier.remove(0);
			if (!visited.add(current)) {
				continue;
			}
			if (current.equals(to)) {
				return true;
			}
			for (Wire wire : wires) {
				if (wire.from().equals(current)) {
					frontier.add(wire.to());
				}
			}
		}
		return false;
	}

	/** The property's <void> wrapper - string, double, and object values live under it. */
	private static Element propertyVoid(Element parent, String name) {
		NodeList children = parent.getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			Node child = children.item(i);
			if (child instanceof Element element && "void".equals(element.getTagName())
					&& name.equals(element.getAttribute("property"))) {
				return element;
			}
		}
		return null;
	}

	/** The cell's display name: the first direct string child of the cell object. */
	private static String firstChildString(Element parent) {
		NodeList children = parent.getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			Node child = children.item(i);
			if (child instanceof Element element && "string".equals(element.getTagName())) {
				return element.getTextContent();
			}
		}
		return null;
	}

	private static String firstPropertyString(Element parent, String name) {
		Element property = propertyVoid(parent, name);
		return property == null ? null : text(property);
	}

	private static String text(Element propertyVoid) {
		NodeList children = propertyVoid.getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			Node child = children.item(i);
			if (child instanceof Element element
					&& ("string".equals(element.getTagName()) || "double".equals(element.getTagName()))) {
				return element.getTextContent();
			}
		}
		return null;
	}

	/**
	 * Every string-valued attribute of a cell: the visual attribute map and the model's
	 * dataMap merged, keyed as the legacy file spells them (producers vary: readable
	 * names, ATTR_* constants, uppercase semantic keys).
	 */
	private static Map<String, String> attributeMap(Element cell) {
		Map<String, String> attrs = new LinkedHashMap<>();
		mergePuts(cell, "attributes", attrs);
		mergePuts(cell, "dataMap", attrs);
		return attrs;
	}

	/** First candidate key present in the map, any casing. */
	private static String resolve(Map<String, String> attrs, String... candidates) {
		for (String candidate : candidates) {
			String value = attrs.get(candidate);
			if (value == null) {
				value = attrs.get(candidate.toLowerCase(Locale.ROOT));
			}
			if (value != null && !value.isBlank()) {
				return value;
			}
		}
		return null;
	}

	/** The attribute's value: a plain string, or an ArrayList flattened to a comma list. */
	private static String attributeValue(Element attributeObject) {
		Element valueVoid = propertyVoid(attributeObject, "value");
		if (valueVoid == null) {
			return null;
		}
		String plain = text(valueVoid);
		if (plain != null) {
			return plain;
		}
		List<String> items = new ArrayList<>();
		collectAddStrings(valueVoid, items);
		return items.isEmpty() ? null : String.join(", ", items);
	}

	private static void collectAddStrings(Element parent, List<String> items) {
		NodeList children = parent.getChildNodes();
		for (int i = 0; i < children.getLength(); i++) {
			Node child = children.item(i);
			if (!(child instanceof Element element)) {
				continue;
			}
			if ("string".equals(element.getTagName())) {
				items.add(element.getTextContent());
			} else {
				collectAddStrings(element, items);
			}
		}
	}

	private static void mergePuts(Element cell, String property, Map<String, String> attrs) {
		Element attributes = propertyVoid(cell, property);
		if (attributes == null) {
			return;
		}
		NodeList puts = attributes.getChildNodes();
		for (int i = 0; i < puts.getLength(); i++) {
			Node putNode = puts.item(i);
			if (!(putNode instanceof Element put) || !"void".equals(put.getTagName())
					|| !"put".equals(put.getAttribute("method"))) {
				continue;
			}
			String key = null;
			String plainValue = null;
			Element attributeObject = null;
			NodeList putChildren = put.getChildNodes();
			for (int j = 0; j < putChildren.getLength(); j++) {
				Node putChild = putChildren.item(j);
				if (putChild instanceof Element element && "string".equals(element.getTagName())) {
					if (key == null) {
						key = element.getTextContent();
					} else if (plainValue == null) {
						plainValue = element.getTextContent();
					}
				} else if (putChild instanceof Element element && "object".equals(element.getTagName())
						&& element.getAttribute("class").contains("Attribute")) {
					attributeObject = element;
				}
			}
			if (key == null) {
				continue;
			}
			if (attributeObject != null) {
				String value = attributeValue(attributeObject);
				if (value != null) {
					attrs.put(key, value);
				}
			} else if (plainValue != null) {
				attrs.put(key, plainValue);
			}
		}
	}
}
