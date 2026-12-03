package core.engine.nodes;

/** The evaluation gate grammar: one comparison like ">0.50" or "<1200" against a headline value. */
final class NodeGates {

	private NodeGates() {
	}

	static boolean compare(double value, String comparison) {
		String text = comparison.trim();
		double bound = parseBound(text);
		if (text.startsWith(">=")) {
			return value >= bound;
		}
		if (text.startsWith("<=")) {
			return value <= bound;
		}
		if (text.startsWith(">")) {
			return value > bound;
		}
		if (text.startsWith("<")) {
			return value < bound;
		}
		if (text.startsWith("!=")) {
			return Math.abs(value - bound) > 1e-12;
		}
		return Math.abs(value - bound) <= 1e-12;
	}

	static double parseBound(String comparison) {
		String text = comparison.trim().replace(">=", "").replace("<=", "")
				.replace("!=", "").replace(">", "").replace("<", "").replace("=", "").trim();
		return Double.parseDouble(text);
	}
}
