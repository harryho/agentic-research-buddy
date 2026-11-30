package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import agent.ProviderConfig;
import agent.ProviderConfig.Setup;
import core.persist.Library;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The model setup (TS-1): local-only config that round-trips, a key that never reaches a
 * flow, a run log, or a thread, a real probe with honest outcomes, the demo/connected/
 * offline banner states, and first-run guidance until success or skip.
 */
class ModelSetupTest {

	@TempDir
	Path workDir;

	@Test
	void configRoundTripsAndTheKeyStaysLocal() throws Exception {
		List<String> presets = ProviderConfig.PRESETS;
		assertEquals(5, presets.size());
		assertTrue(presetStream(presets).anyMatch(p -> p.contains("localhost")), "a local preset exists");

		Path path = ProviderConfig.defaultPath(workDir);
		Setup setup = new Setup("openai-compat", "http://localhost:1234/v1", "test-model",
				"sk-supersecret-key");
		ProviderConfig.save(path, setup);
		Setup loaded = ProviderConfig.load(path).orElseThrow();
		assertEquals(setup, loaded, "the setup round-trips");
		assertEquals("sk-…", loaded.maskedKey(), "the key masks for display");

		// the key never reaches a flow version, a run log, or a thread file: real artifacts
		Library library = new Library(workDir);
		library.createProject("roundtrip");
		core.model.FlowDocument doc = library.copyDemo("gradrate-ols", "roundtrip");
		library.saveVersion("roundtrip", doc, new core.model.RequirementThread("thread-rt", java.util.List.of()));

		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(4L).workDir(workDir));
		engine.restore(doc);
		engine.propose(engine.document(), "card-1", "harry");
		engine.userConfirmBuild("card-1", "harry");
		engine.materialize("harry");
		engine.userConfirmRun("harry");
		engine.startRun("harry").future().get(120, java.util.concurrent.TimeUnit.SECONDS);

		try (Stream<Path> files = Files.walk(workDir)) {
			List<Path> leaks = files
					.filter(Files::isRegularFile)
					.filter(p -> !p.startsWith(workDir.resolve("config")))
					.filter(p -> {
						try {
							return new String(Files.readAllBytes(p),
									java.nio.charset.StandardCharsets.UTF_8)
									.contains("sk-supersecret-key");
						} catch (Exception e) {
							return false;
						}
					})
					.toList();
			assertTrue(leaks.isEmpty(), "the key must stay out of artifacts: " + leaks);
		}
	}

	private Stream<String> presetStream(List<String> presets) {
		return presets.stream();
	}

	@Test
	void theProbeIsRealAndHonest() {
		Setup demo = new Setup("demo", "", "test", "");
		assertTrue(ProviderConfig.probe(demo), "the demo provider always answers honestly");

		// an unusable endpoint fails fast and honestly (empty base url breaks the request uri)
		Setup unreachable = new Setup("openai-compat", "", "m", "");
		assertFalse(ProviderConfig.probe(unreachable), "an unusable endpoint says so");
	}

	@Test
	void bannerStatesAndFirstRunMarker() throws Exception {
		assertEquals("demo", ProviderConfig.bannerFor(false, true), "no setup: demo banner");
		assertEquals("connected", ProviderConfig.bannerFor(true, true));
		assertEquals("offline", ProviderConfig.bannerFor(true, false));

		assertTrue(ProviderConfig.firstRunPending(workDir), "first run starts pending");
		ProviderConfig.markFirstRunDone(workDir);
		assertFalse(ProviderConfig.firstRunPending(workDir), "success clears the guidance");
	}

	@Test
	void theDialogWiresProbeAndSaveAndSkip() throws Exception {
		Setup[] saved = new Setup[1];
		ModelSetupDialog dialog = new ModelSetupDialog(null, workDir,
				new Setup("openai-compat", "", "m", "k"), setup -> saved[0] = setup);
		assertTrue(dialog.probeLabel().getText().contains("first run"),
				"first-run guidance is present");
		javax.swing.SwingUtilities.invokeAndWait(() -> dialog.testButton().doClick());
		// the probe runs on a thread; give it a moment to report honestly
		for (int i = 0; i < 100 && !dialog.probeLabel().getText().contains("no response"); i++) {
			Thread.sleep(50);
		}
		assertTrue(dialog.probeLabel().getText().contains("no response"),
				"the probe reports the honest failure, label was: '"
						+ dialog.probeLabel().getText() + "'");
		javax.swing.SwingUtilities.invokeAndWait(() -> dialog.saveButton().doClick());
		assertEquals("openai-compat", saved[0].provider(), "save routes the setup");
		assertEquals("", saved[0].baseUrl());
		javax.swing.SwingUtilities.invokeAndWait(() -> dialog.skipButton().doClick());
	}
}
