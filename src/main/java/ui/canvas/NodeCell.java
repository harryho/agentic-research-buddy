package ui.canvas;

import java.util.List;
import java.util.Map;

/**
 * A node as the canvas sees it: identity plus type, rendered as a cell. A value class so
 * the graph model's vertex comparisons stay structural. The canvas vocabulary maps node
 * types to the sketch's friendly names and derives a one-line subtitle from the params.
 */
public record NodeCell(String id, String type) {

	private static final Map<String, String> TITLES = Map.ofEntries(
			Map.entry("import-csv", "Import Data"),
			Map.entry("clean-drop-missing", "Clean / Impute"),
			Map.entry("ols-regression", "OLS"),
			Map.entry("random-forest", "Random Forest"),
			Map.entry("knn-classify", "kNN"),
			Map.entry("svm-classify", "SVM"),
			Map.entry("eval-regression", "Evaluate"),
			Map.entry("eval-classification", "Evaluate"),
			Map.entry("residuals-plot", "Residuals"),
			Map.entry("scatter-plot", "Scatter"),
			Map.entry("prediction-table", "Predictions"),
			Map.entry("equation", "Equation"),
			Map.entry("explanation-standard", "Standard Report"),
			Map.entry("legacy-note", "Legacy"));

	public String label() {
		return title() + "\n" + type;
	}

	/** The sketch's friendly name, or the label a legacy import carried over. */
	public static String titleFor(String type, Map<String, Object> params) {
		Object label = params.get("label");
		if (label != null && !String.valueOf(label).isBlank()) {
			return String.valueOf(label);
		}
		return TITLES.getOrDefault(type, type);
	}

	/** The sketch's friendly name for the node's type; unknown types fall back to the id. */
	public String title() {
		return TITLES.getOrDefault(type, type);
	}

	/** A one-line subtitle from the node's params, in the sketch's style. */
	public static String subtitleFor(String type, Map<String, Object> params) {
		return switch (type) {
			case "import-csv" -> basename(String.valueOf(params.getOrDefault("path", ""))) + " table";
			case "clean-drop-missing" -> "median impute";
			case "ols-regression", "random-forest", "knn-classify", "svm-classify" -> featuresToTarget(params);
			case "eval-regression", "eval-classification" -> "vs " + basename(String.valueOf(
					params.getOrDefault("actual", "")));
			case "residuals-plot", "scatter-plot" -> basename(String.valueOf(
					params.getOrDefault("actual", "")));
			case "equation", "explanation-standard" -> String.valueOf(
					params.getOrDefault("dependent", "")) + " ~ "
					+ String.valueOf(params.getOrDefault("independent", ""));
			default -> String.valueOf(params.getOrDefault("mode", params.getOrDefault("out", "")));
		};
	}

	private static String featuresToTarget(Map<String, Object> params) {
		List<String> features = List.of(String.valueOf(params.getOrDefault("features", ""))
				.split(","));
		String featureText = String.join(", ", features.stream().map(String::trim).toList());
		return featureText + " → " + params.getOrDefault("target", "");
	}

	private static String basename(String path) {
		int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
		String name = slash >= 0 ? path.substring(slash + 1) : path;
		int dot = name.lastIndexOf('.');
		return dot > 0 ? name.substring(0, dot) : name;
	}
}
