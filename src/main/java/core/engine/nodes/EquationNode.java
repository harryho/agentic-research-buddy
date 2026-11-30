package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.util.ArrayList;
import java.util.List;
import tech.tablesaw.api.Table;

/**
 * The equation declaration of the ancestor studio: it names the dependent and independent
 * variables of the model and validates that the data carries them. The rows pass through
 * unchanged - the declaration shapes the estimation downstream, it never reshapes the data.
 */
public final class EquationNode {

	private EquationNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("equation", "logic",
				"declares the model equation (dependent and independent variables) and validates its columns",
				List.of(new ParamSpec("dependent", "string", "dependent variable column", true),
						new ParamSpec("independent", "string", "comma list of independent variable columns", true)),
				1, 1, false);
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object upstream = ctx.soleInput();
			if (!(upstream instanceof Table table)) {
				throw new IllegalStateException("equation node '" + node.id() + "' needs a table upstream");
			}
			String dependent = String.valueOf(node.params().get("dependent"));
			List<String> independent = NodeData.features(
					String.valueOf(node.params().get("independent")));
			List<String> missing = new ArrayList<>();
			if (!table.columnNames().contains(dependent)) {
				missing.add(dependent);
			}
			for (String column : independent) {
				if (!table.columnNames().contains(column)) {
					missing.add(column);
				}
			}
			if (!missing.isEmpty()) {
				throw new IllegalStateException("equation node '" + node.id()
						+ "' names column(s) the data does not carry: " + String.join(", ", missing));
			}
			return table;
		};
	}
}
