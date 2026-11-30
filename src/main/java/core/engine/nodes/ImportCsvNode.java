package core.engine.nodes;

import core.engine.NodeContext;
import core.engine.NodeExecutor;
import core.model.Node;
import core.registry.NodeDescriptor;
import core.registry.ParamSpec;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import tech.tablesaw.api.Table;

public final class ImportCsvNode {

	private ImportCsvNode() {
	}

	public static NodeDescriptor descriptor() {
		return new NodeDescriptor("import-csv", "import", "load a CSV dataset from the run work dir",
				List.of(new ParamSpec("path", "string", "csv file name", true),
						new ParamSpec("separator", "string",
								"column separator character, default comma (tab for legacy tsv)", false)),
				0, 1, false);
	}

	public static NodeExecutor executor() {
		return (Node node, NodeContext ctx) -> {
			Object pathValue = node.params().get("path");
			if (pathValue == null) {
				throw new IllegalArgumentException("import-csv node '" + node.id() + "' is missing param: path");
			}
			Path csvPath = ctx.workDir().resolve(String.valueOf(pathValue));
			Object separator = node.params().get("separator");
			if (separator == null || String.valueOf(separator).isBlank()) {
				return Table.read().csv(csvPath.toFile());
			}
			char sep = separatorChar(String.valueOf(separator));
			tech.tablesaw.io.csv.CsvReadOptions options = tech.tablesaw.io.csv.CsvReadOptions
					.builder(csvPath.toFile()).separator(sep).build();
			return Table.read().csv(options);
		};
	}

	/** The separator param is a one-character literal; a tab arrives as the escape \t. */
	public static char separatorChar(String raw) {
		if ("\\t".equals(raw)) {
			return '\t';
		}
		return raw.charAt(0);
	}
}
