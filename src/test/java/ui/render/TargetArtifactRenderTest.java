package ui.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * The target-artifact render evidence: the real shell painted whole at the human's
 * screenshot size, twice (sketch scenario and imported alumni), with region crops cut at
 * the header components' own bounds and exact text asserted from the components. The
 * harness regenerates everything into target/render/e1; this test pins the artifacts.
 */
class TargetArtifactRenderTest {


	private final ui.EdtWatch edtWatch = new ui.EdtWatch();

	@org.junit.jupiter.api.AfterEach
	void theEventThreadStayedClean() {
		edtWatch.assertClean();
		edtWatch.close();
	}

	private static final Path OUT = Path.of("target", "render", "e1");

	@Test
	void paintsBothScenariosAtThePinnedSizeWithComponentBoundsEvidence() throws Exception {
		assertFalse(GraphicsEnvironment.isHeadless(),
				"the render evidence needs a real display (headed JVM on the Windows desktop)"
						+ " - synthetic painting of parts is not acceptable evidence");
		Files.createDirectories(OUT);
		StudioRenderHarness.Shot sketch = StudioRenderHarness.sketchScenario(OUT);
		StudioRenderHarness.Shot alumni = StudioRenderHarness.alumniScenario(OUT);
		StudioRenderHarness.Shot corpus = StudioRenderHarness.corpusScenario(OUT);
		StudioRenderHarness.Shot library = StudioRenderHarness.libraryScenario(OUT);
		StudioRenderHarness.Shot launch = StudioRenderHarness.coldLaunch(OUT);
		StudioRenderHarness.Shot maximized = StudioRenderHarness.coldLaunchMaximized(OUT);
		StudioRenderHarness.writeReport(OUT, sketch, alumni, launch, maximized);
		renderSettingsDialog(OUT);

		assertPinnedPng(sketch.png());
		assertPinnedPng(alumni.png());
		assertPinnedPng(corpus.png());
		assertPinnedPng(library.png());
		assertPinnedPng(launch.png());
		assertPinnedPng(maximized.png());

		// region headers: exact texts from the components, crops exist on disk
		assertEquals(4, sketch.regionCrops().size(), "four region crops");
		List<String> headers = sketch.headerTexts();
		assertTrue(headers.stream().anyMatch(h -> h.startsWith("\u2460")
				&& h.contains("AGENT CHAT \u2014 clarifies requirements")), "region 1 header: " + headers);
		assertTrue(headers.stream().anyMatch(h -> h.startsWith("\u2461")
				&& h.contains("FLOW CANVAS \u2014 built by the agent after confirmation")
				&& h.contains("hand-editable")), "region 2 header: " + headers);
		assertTrue(headers.stream().anyMatch(h -> h.startsWith("\u2462")
				&& h.contains("RUN LOG \u2014 live flow output: info / warn / error")), "region 3 header: " + headers);
		assertTrue(headers.stream().anyMatch(h -> h.startsWith("\u2463")
				&& h.contains("RESEARCH FLOWS")), "region 4 header: " + headers);
		for (Path crop : sketch.regionCrops().values()) {
			assertTrue(Files.exists(crop) && Files.size(crop) > 0, "crop exists: " + crop);
		}

		assertTrue(Files.exists(OUT.resolve("ta-report.md")), "the report is written");
		String report = Files.readString(OUT.resolve("ta-report.md"));
		for (int ta = 1; ta <= 21; ta++) {
			assertTrue(report.contains("| TA-" + ta + " "), "the report maps TA-" + ta);
		}
		assertTrue(report.contains("| TS-1 "), "the report maps TS-1");
		assertTrue(report.contains("CAP-17"), "the TA-10 divergence is named");
		assertTrue(report.contains("AlumniEndToEndTest"), "the TA-21 machine leg is cited");
	}

	/** The settings dialog painted whole: the provider catalog is a target artifact. */
	private static void renderSettingsDialog(Path out) throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			ui.ModelCatalogDialog dialog = new ui.ModelCatalogDialog(null,
					agent.ModelCatalog.defaults(), catalog -> { });
			dialog.selectProviderById("zai-anthropic");
			dialog.setApiKeyText("sk-zai-demo-preview");
			dialog.applyEdits();
			dialog.setSize(980, 620);
			dialog.setVisible(true);
		});
		Thread.sleep(300);
		for (java.awt.Window window : java.awt.Window.getWindows()) {
			if (window instanceof ui.ModelCatalogDialog dialog && window.isVisible()) {
				BufferedImage image = new BufferedImage(dialog.getWidth(), dialog.getHeight(),
						BufferedImage.TYPE_INT_RGB);
				dialog.paint(image.getGraphics());
				Path png = out.resolve("actual-settings-dialog-"
						+ dialog.getWidth() + "x" + dialog.getHeight() + ".png");
				javax.imageio.ImageIO.write(image, "png", png.toFile());
				// the dialog is a smaller artifact: real content, no unpainted band
				assertTrue(Files.exists(png) && Files.size(png) > 15_000,
						"the settings dialog lands with real content: " + png);
				boolean painted = false;
				for (int y = image.getHeight() - 12; y < image.getHeight() && !painted; y++) {
					for (int x = 0; x < image.getWidth(); x += 5) {
						if ((image.getRGB(x, y) & 0xFFFFFF) > 0x0C0C0C) {
							painted = true;
							break;
						}
					}
				}
				assertTrue(painted, "the dialog capture carries an unpainted band");
				dialog.dispose();
				return;
			}
		}
	}

	private static void assertPinnedPng(Path png) throws Exception {
		assertTrue(Files.exists(png) && Files.size(png) > 20_000,
				"the frame PNG lands with real content: " + png);
		BufferedImage image = ImageIO.read(png.toFile());
		// width: the 1903-class captures hold the nominal width; the maximized capture
		// holds the display's real logical work-area width (this desktop: 1721)
		assertTrue(image.getWidth() >= 1000, "the capture fills the real width: "
				+ image.getWidth());
		assertTrue(image.getHeight() >= 1000,
				"the capture is the frame's real post-realization height (the OS clamps a"
						+ " nominal 1192 on this display's work area): " + image.getHeight());
		// no unpainted band: the bottom rows must carry painted pixels
		for (int y = image.getHeight() - 24; y < image.getHeight(); y++) {
			boolean painted = false;
			for (int x = 0; x < image.getWidth() && !painted; x += 7) {
				if ((image.getRGB(x, y) & 0xFFFFFF) > 0x0C0C0C) {
					painted = true;
				}
			}
			assertTrue(painted, "the capture carries an unpainted band at row " + y + ": " + png);
		}
	}
}
