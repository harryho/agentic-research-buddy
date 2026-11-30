package core.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.model.FlowDocument;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The demo run's artifacts: the eval metrics table and the residual-vs-fitted plot land as
 * real files in the workspace, and the plot carries the red zero line over fitted values.
 */
class EvalArtifactTest {

	@TempDir
	Path workDir;

	@Test
	void aRealRunLandsMetricsCsvAndResidualsPngWithZeroLine() throws Exception {
		Files.writeString(workDir.resolve("data.csv"),
				"budget,enrol,staff,gradrate\n100,20,15,50\n150,25,18,60\n200,30,20,72\n250,35,22,80\n");
		FlowEngine engine = new FlowEngine(RunConfig.seeded(11L).workDir(workDir));
		FlowDocument doc = new FlowDocument("gradrate", 1,
				List.of(
						new core.model.Node("import-1", "import-csv", Map.of("path", "data.csv")),
						new core.model.Node("rf-1", "random-forest",
								Map.of("target", "gradrate", "features", "budget,enrol,staff")),
						new core.model.Node("eval-1", "eval-regression",
								Map.of("actual", "gradrate", "predicted", "predicted")),
						new core.model.Node("plot-1", "residuals-plot",
								Map.of("actual", "gradrate", "predicted", "predicted"))),
				List.of(new core.model.Wire("import-1", "rf-1"), new core.model.Wire("rf-1", "eval-1"),
						new core.model.Wire("rf-1", "plot-1")),
				11L, new core.model.Provenance("hand-built", "harry", "2026-11-24T09:00:00Z"),
				"thread-1", List.of());
		engine.propose(doc, "card-1", "buddy");
		engine.userConfirmBuild("card-1", "harry");
		engine.materialize("harry");
		engine.userConfirmRun("harry");
		engine.startRun("harry").future().get(120, java.util.concurrent.TimeUnit.SECONDS);

		Path metrics = workDir.resolve("metrics.csv");
		Path plot = workDir.resolve("residuals.png");
		assertTrue(Files.exists(metrics), "the eval metrics csv exists");
		String csv = Files.readString(metrics);
		assertTrue(csv.contains("r2") && csv.contains("rmse"), "the metrics rows are the real ones");
		assertTrue(Files.exists(plot), "the residuals plot exists");
		BufferedImage image = ImageIO.read(plot.toFile());
		assertEquals(500, image.getWidth());
		int red = 0;
		for (int x = 40; x < 460; x++) {
			int rgb = image.getRGB(x, 300) & 0xFFFFFF;
			if ((rgb >> 16) > 150 && ((rgb >> 8) & 0xFF) < 90 && (rgb & 0xFF) < 90) {
				red++;
			}
		}
		assertTrue(red > 100, "the red zero line spans the plot, found " + red + " red pixels");
	}
}
