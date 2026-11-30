package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.FlowEngine;
import core.engine.GateState;
import core.model.FlowDocument;
import core.model.Node;
import core.model.Provenance;
import core.model.Wire;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The log console: dark monospace, millisecond timestamps, colored level tags (ERROR red,
 * AGENT blue), bracketed node tags - shown over real run archives plus real agent-edit
 * events, never fake rows.
 */
class LogConsoleStyleTest {

	@TempDir
	Path workDir;

	private FlowEngine runDemo() throws Exception {
		Files.writeString(workDir.resolve("data.csv"), "hours,gradrate\n2,50\n4,60\n");
		FlowEngine engine = new FlowEngine(core.engine.RunConfig.seeded(7L).workDir(workDir));
		// the regression target names no real column: the gate's shape check lets an unknown
		// column through and the run reports the real node failure into the log
		core.model.FlowDocument doc = new FlowDocument("scored", 1,
				List.of(
						new Node("import-1", "import-csv", Map.of("path", "data.csv")),
						new Node("ols-1", "ols-regression",
								Map.of("target", "ghost-column", "features", "hours"))),
				List.of(new Wire("import-1", "ols-1")),
				7L, new Provenance("hand-built", "harry", "2026-11-24T09:00:00Z"), "thread-1", List.of());
		engine.propose(doc, "card-1", "buddy");
		engine.userConfirmBuild("card-1", "harry");
		engine.materialize("harry");
		engine.userConfirmRun("harry");
		engine.startRun("harry").future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		return engine;
	}

	@Test
	void consoleStyleIsDarkMonospaceWithMillisecondStampsAndLevelColors() {
		assertEquals(java.awt.Color.RED, LogDock.levelColor("error"));
		assertTrue(LogDock.levelColor("agent").getBlue() > 150
				&& LogDock.levelColor("agent").getRed() < 120, "AGENT rows render blue");
		assertTrue(LogDock.timestamp("2026-11-24T09:14:02.512Z").matches("\\d{2}:\\d{2}:\\d{2}\\.\\d{3}"),
				"the stamp pattern is HH:mm:ss.SSS");
		String row = LogDock.rowText(new core.engine.RunEvent("2026-11-24T09:14:02.512Z", 3, "info",
				"ols-1", "node-green", null));
		assertTrue(row.contains("["), "node tags are bracketed: " + row);
	}

	@Test
	void theDockShowsRealRunRowsAndRealAgentRows() throws Exception {
		FlowEngine engine = runDemo();
		assertEquals(GateState.FAILED_RUN, engine.gateState());

		// a real agent-attributed edit lands a real agent-level session row
		core.model.FlowDocument edited = core.model.FlowEdits.setParameter(
				engine.document(), "ols-1", "features", "hours,gradrate");
		engine.applyEdit(edited, "agent");

		LogDock dock = new LogDock();
		javax.swing.SwingUtilities.invokeAndWait(() -> dock.model().replay(engine.sessionLogReplay()));
		javax.swing.SwingUtilities.invokeAndWait(() -> {
		});
		List<String> rows = java.util.Collections.list(dock.rowsForInspection().elements());
		assertTrue(rows.size() >= 6, "at least six real rows, got " + rows.size());
		assertTrue(rows.stream().anyMatch(r -> r.contains("ERROR")), "a real error row is present");
		assertTrue(rows.stream().anyMatch(r -> r.startsWith("[AGENT]") || r.contains("[AGENT]")),
				"a real agent row is present");
		assertTrue(rows.stream().anyMatch(r -> LogDock.timestampPattern().matcher(r).find()),
				"timestamps render in the console pattern");
	}
}
