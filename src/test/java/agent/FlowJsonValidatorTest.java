package agent;

import core.registry.NodeRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The document the live model actually produced must validate and stage. */
class FlowJsonValidatorTest {

	@Test
	void theLiveDocumentSeparatorNormalizesAndValidates(@TempDir Path workDir) throws Exception {
		Files.copy(Path.of("src/main/resources/demo/data/alumni1.txt"),
				workDir.resolve("alumni1.txt"));
		String json = "{\"name\": \"alumni-scratch\", \"nodes\": ["
				+ "{\"id\": \"import-1\", \"type\": \"import-csv\", \"params\": {\"path\": \"alumni1.txt\", \"separator\": \"\\t\"}},"
				+ "{\"id\": \"eq-1\", \"type\": \"equation\", \"params\": {\"dependent\": \"AlumniGivingRate\", \"independent\": \"StudentFacultyRatio\"}},"
				+ "{\"id\": \"ols-1\", \"type\": \"ols-regression\", \"params\": {\"target\": \"AlumniGivingRate\", \"features\": \"StudentFacultyRatio\"}},"
				+ "{\"id\": \"r2-1\", \"type\": \"eval-regression\", \"params\": {\"actual\": \"AlumniGivingRate\", \"predicted\": \"predicted\", \"statistic\": \"adjusted-r2\", \"features\": \"StudentFacultyRatio\"}},"
				+ "{\"id\": \"p-1\", \"type\": \"eval-regression\", \"params\": {\"actual\": \"AlumniGivingRate\", \"predicted\": \"predicted\", \"statistic\": \"p-values\", \"features\": \"StudentFacultyRatio\"}},"
				+ "{\"id\": \"std-1\", \"type\": \"explanation-standard\", \"params\": {\"dependent\": \"AlumniGivingRate\", \"independent\": \"StudentFacultyRatio\"}}"
				+ "], \"wires\": ["
				+ "{\"from\": \"import-1\", \"to\": \"eq-1\"}, {\"from\": \"eq-1\", \"to\": \"ols-1\"},"
				+ "{\"from\": \"ols-1\", \"to\": \"r2-1\"}, {\"from\": \"r2-1\", \"to\": \"p-1\"},"
				+ "{\"from\": \"p-1\", \"to\": \"std-1\"} ] }";
		NodeRegistry registry = NodeRegistry.standard();
		FlowJsonValidator.Result result = FlowJsonValidator.validate(json, registry, workDir);
		System.out.println("OK=" + result.ok());
		for (String error : result.errors()) {
			System.out.println("ERROR: " + error);
		}
		// the same facts ColumnShapes bases its decision on
		System.out.println("EXISTS=" + Files.exists(workDir.resolve("alumni1.txt")));
		String first = Files.readAllLines(workDir.resolve("alumni1.txt")).get(0);
		System.out.println("FIRSTLINE=" + first);
		char sep = core.engine.nodes.ImportCsvNode.separatorChar("\t");
		System.out.println("SEPCODE=" + (int) sep);
		for (String c : first.split(java.util.regex.Pattern.quote(String.valueOf(sep)))) {
			System.out.println("COL=" + c.trim());
		}
		// the document the validator built, re-parsed through the engine's own reader
		if (result.document() != null) {
			List<core.model.Node> nodes = result.document().nodes();
			System.out.println("NODE0PARAMS=" + nodes.get(0).params());
		}
	}
}
