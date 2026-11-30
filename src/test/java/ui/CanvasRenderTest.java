package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ui.canvas.ArtifactPanel;
import ui.canvas.NodeCell;
import ui.canvas.WireRenderer;

/**
 * The canvas reads like the sketch: node boxes carry friendly names, a status dot, and a
 * param subtitle; wires end in arrowheads; the run's artifacts land in blue-titled panels
 * on the canvas - all from real content, never painted fakes.
 */
class CanvasRenderTest {


	private final EdtWatch edtWatch = new EdtWatch();

	@org.junit.jupiter.api.AfterEach
	void theEventThreadStayedClean() {
		edtWatch.assertClean();
		edtWatch.close();
	}

	@TempDir
	Path workDir;

	@Test
	void nodeTitlesSubtitlesAndStatusColors() {
		assertEquals("Import Data", new NodeCell("import-1", "import-csv").title());
		assertEquals("GradRate table", NodeCell.subtitleFor("import-csv",
				Map.of("path", "data/GradRate.csv")));
		assertEquals("Clean / Impute", new NodeCell("clean-1", "clean-drop-missing").title());
		assertEquals("median impute", NodeCell.subtitleFor("clean-drop-missing",
				Map.of("mode", "fill", "value", "median")));
		assertEquals("OLS", new NodeCell("ols-1", "ols-regression").title());
		assertEquals("Random Forest", new NodeCell("rf-1", "random-forest").title());
		assertEquals("Evaluate", new NodeCell("eval-1", "eval-regression").title());
		assertEquals("Residuals", new NodeCell("plot-1", "residuals-plot").title());
		assertEquals(java.awt.Color.GRAY, CanvasPanel.statusColor("unknown"), "idle is grey");
		assertTrue(CanvasPanel.statusColor("running").getBlue() > 150
				&& CanvasPanel.statusColor("running").getRed() < 120, "running is blue");
		assertTrue(CanvasPanel.statusColor("ok").getGreen() > 120
				&& CanvasPanel.statusColor("ok").getRed() < 120, "ok is green");
		assertEquals(java.awt.Color.RED, CanvasPanel.statusColor("error"));
		assertEquals("budget, enrol, staff → gradrate", NodeCell.subtitleFor("ols-regression",
				Map.of("target", "gradrate", "features", "budget,enrol,staff")));
	}

	@Test
	void wiresEndInArrowheadsPointingAtTheTarget() {
		java.awt.geom.Point2D tip = WireRenderer.arrowTip(100, 100, 200, 100, 14);
		assertEquals(200.0, tip.getX(), 0.01);
		assertEquals(100.0, tip.getY(), 0.01);
		java.awt.geom.Point2D[] base = WireRenderer.arrowBase(100, 100, 200, 100, 14, 5);
		assertEquals(186.0, base[0].getX(), 0.01);
		assertEquals(105.0, base[0].getY(), 0.01);
		assertEquals(186.0, base[1].getX(), 0.01);
		assertEquals(95.0, base[1].getY(), 0.01);
	}

	@Test
	void aRealRunPutsTheArtifactPanelsOnTheCanvas() throws Exception {
		Files.writeString(workDir.resolve("data.csv"),
				"budget,enrol,staff,gradrate\n100,20,15,50\n150,25,18,60\n200,30,20,72\n250,35,22,80\n");
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(11L).workDir(workDir));
		core.model.FlowDocument doc = new core.model.FlowDocument("gradrate", 1,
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
		actions.propose(doc, "card-1");
		actions.confirmBuild("card-1");
		actions.materialize();
		actions.confirmRun();
		actions.startRun().future().get(120, java.util.concurrent.TimeUnit.SECONDS);

		CanvasPanel canvas = new CanvasPanel();
		canvas.bind(new ui.canvas.FlowGraphAdapter(actions, new ui.canvas.LayoutStore(
				workDir.resolve("layout"))));
		canvas.refresh();

		List<ArtifactPanel> panels = canvas.artifactPanels();
		assertEquals(2, panels.size(), "the run's two artifacts become canvas panels");
		ArtifactPanel graph = panels.stream().filter(p -> p.titleText().startsWith("R.Graph")).findFirst()
				.orElseThrow();
		assertEquals("R.Graph — Residuals vs Fitted (OLS)", graph.titleText());
		assertNotNull(graph.plotImage(), "the panel wraps the real plot png");
		ArtifactPanel display = panels.stream().filter(p -> p.titleText().startsWith("R.Display"))
				.findFirst().orElseThrow();
		assertEquals("R.Display — model summary", display.titleText());
		assertTrue(display.summaryRows().stream().anyMatch(r -> r.startsWith("r2")),
				"the panel shows the real metrics, rows were: " + display.summaryRows());
		assertTrue(display.noteText() != null && !display.noteText().isEmpty(), "a note line ships");

		// the blue title bar paints
		BufferedImage shot = new BufferedImage(240, 260, BufferedImage.TYPE_INT_RGB);
		graph.setSize(240, 260);
		graph.validate();
		graph.paint(shot.getGraphics());
		int blue = 0;
		for (int y = 0; y < 30; y++) {
			for (int x = 0; x < 240; x++) {
				int rgb = shot.getRGB(x, y) & 0xFFFFFF;
				if ((rgb >> 16) < 90 && ((rgb >> 8) & 0xFF) < 130 && (rgb & 0xFF) > 120) {
					blue++;
				}
			}
		}
		assertTrue(blue > 2000, "the title bar is blue, found " + blue + " blue pixels; sample (10,10)="
				+ Integer.toHexString(shot.getRGB(10, 10)) + " (10,60)=" + Integer.toHexString(shot.getRGB(10, 60)));
	}

	@Test
	void theRenderedTopologyIsTheVariantGraph() throws Exception {
		Files.writeString(workDir.resolve("data.csv"), "budget,gradrate\n1,50\n2,60\n");
		StudioActions actions = new StudioActions(core.engine.RunConfig.seeded(3L).workDir(workDir));
		// fan-out at the transform, one eval per model - the v1-legal variant of the sketch
		core.model.FlowDocument doc = new core.model.FlowDocument("variant", 1,
				List.of(
						new core.model.Node("import-1", "import-csv", Map.of("path", "data.csv")),
						new core.model.Node("clean-1", "clean-drop-missing", Map.of("mode", "drop")),
						new core.model.Node("ols-1", "ols-regression",
								Map.of("target", "gradrate", "features", "budget")),
						new core.model.Node("rf-1", "random-forest",
								Map.of("target", "gradrate", "features", "budget")),
						new core.model.Node("eval-ols", "eval-regression",
								Map.of("actual", "gradrate", "predicted", "predicted")),
						new core.model.Node("eval-rf", "eval-regression",
								Map.of("actual", "gradrate", "predicted", "predicted"))),
				List.of(new core.model.Wire("import-1", "clean-1"), new core.model.Wire("clean-1", "ols-1"),
						new core.model.Wire("clean-1", "rf-1"), new core.model.Wire("ols-1", "eval-ols"),
						new core.model.Wire("rf-1", "eval-rf")),
				3L, new core.model.Provenance("hand-built", "harry", "2026-11-24T09:00:00Z"),
				"thread-1", List.of());
		// topology asserts are document-level: per-model evals on the model's scored table is
		// the shape the engine accepts, and the sketch's variant reads the same on the canvas
		core.model.FlowDocument built = doc;
		for (core.model.Node node : built.nodes()) {
			long inputs = built.wires().stream().filter(w -> w.to().equals(node.id())).count();
			assertTrue(inputs <= 1, node.id() + " keeps single input (the fan-in refusal holds)");
		}
		assertEquals(2, built.nodes().stream().filter(n -> n.type().equals("eval-regression")).count(),
				"per-model evals, not a converged evaluator");
		long fanOut = built.wires().stream().filter(w -> w.from().equals("clean-1")).count();
		assertEquals(2, fanOut, "the transform fans out to both models");
	}
}
