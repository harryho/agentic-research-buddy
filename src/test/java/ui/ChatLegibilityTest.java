package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import agent.AgentDrafts;
import agent.AgentLoop;
import agent.AgentTools;
import agent.Provider;
import agent.ToolRegistry;
import core.engine.RunConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The chat is legible: every agent answer names the model that produced it, the banner
 * names the active provider and model, a running agent turn stops at the next round
 * boundary with the partial state shown honestly, and gate refusals render as chat rows.
 */
class ChatLegibilityTest {

	@TempDir
	Path workDir;

	@Test
	void theOutcomeCarriesTheModelSoTheChatCanNameIt() throws Exception {
		Files.writeString(workDir.resolve("gradrate.csv"), "hours,gradrate\n2,50\n4,60\n");
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry registry = new ToolRegistry();
		AgentDrafts drafts = new AgentDrafts(engine);
		AgentTools.install(registry, engine, drafts, workDir,
				() -> new core.model.RequirementThread("t", List.of()), () -> java.util.Set.of());
		AgentLoop loop = new AgentLoop(
				request -> Provider.Response.text("answered"),
				registry, "glm-5.3-flash", () -> List.of(), 4000);

		AgentLoop.Outcome outcome = loop.run("hello");

		assertEquals("glm-5.3-flash", outcome.model(),
				"the outcome carries the model that produced the answer");
	}

	@Test
	void theBannerNamesTheProviderAndModelOnceConfigured() throws Exception {
		agent.ProviderSession session = new agent.ProviderSession(workDir);
		session.apply(new agent.ProviderConfig.Setup("openai-compat",
				"http://127.0.0.1:9/v1", "glm-5.3-flash", "k"));

		String banner = session.bannerLine();
		assertTrue(banner.contains("glm-5.3-flash"),
				"the banner names the model: " + banner);
		assertTrue(banner.contains("offline") || banner.contains("checking"),
				"an unreachable endpoint stays honest: " + banner);
	}

	@Test
	void aStopEndsTheTurnAtTheNextRoundBoundaryWithThePartialState() throws Exception {
		Files.writeString(workDir.resolve("gradrate.csv"), "hours,gradrate\n2,50\n4,60\n");
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry registry = new ToolRegistry();
		AgentDrafts drafts = new AgentDrafts(engine);
		AgentTools.install(registry, engine, drafts, workDir,
				() -> new core.model.RequirementThread("t", List.of()), () -> java.util.Set.of());

		// the model's first round calls a read-only tool AND arms the stop: the turn must
		// end at the next round boundary, mid-conversation, honestly
		AgentLoop loop = new AgentLoop(request -> {
			loopStop().stopRequested = true;
			return Provider.Response.text("").withToolCalls(
					new Provider.ToolCall("get_registry_digest", Map.of()));
		}, registry, "glm-5.3-flash", () -> List.of(), 4000);
		registerSelf(loop);

		AgentLoop.Outcome outcome = loop.run("improve the model");

		assertEquals(AgentLoop.Kind.STOPPED, outcome.kind(),
				"the stop ends the turn: " + outcome.message());
		assertTrue(outcome.message().contains("stopped"), "the partial state is named: "
				+ outcome.message());
		assertTrue(outcome.model().equals("glm-5.3-flash"), "the stopped turn names its model");
	}

	@Test
	void aGateRefusalRendersAsAChatRowNotConsoleNoise() throws Exception {
		Files.writeString(workDir.resolve("gradrate.csv"), "hours,gradrate\n2,50\n4,60\n");
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(7L).workDir(workDir));
		StudioActions actions = new StudioActions(
				core.engine.RunConfig.seeded(7L).workDir(workDir));
		actions.bind(new LogDock.LogDockModel());
		AgentChatPanel chat = new AgentChatPanel();
		javax.swing.JLabel gateLabel = new javax.swing.JLabel();

		// confirm-build with no proposal on the table: the gate refuses
		java.lang.Runnable confirm = () -> actions.confirmBuild("card-1");
		StudioShell.reportStateToChat(gateLabel, actions, confirm, chat);

		assertTrue(chat.model().transcript().stream()
						.anyMatch(m -> m.text().contains("click 'confirm build'")),
				"the refusal lands as a chat row telling the next press: "
						+ chat.model().transcript());
		assertTrue(gateLabel.getText().startsWith("gate: IDLE — click"),
				"the gate label carries the state and the next press, short: " + gateLabel.getText());
	}

	private void registerSelf(AgentLoop loop) {
		// the scripted provider arms the stop through the loop reference captured above
		loopFieldRef = loop;
	}

	private AgentLoop loopFieldRef;

	private AgentLoop loopStop() {
		return loopFieldRef;
	}

	@Test
	void aSavedModelSelectionAppliesToTheNextTurnWithoutARestart() throws Exception {
		Files.writeString(workDir.resolve("gradrate.csv"), "hours,gradrate\n2,50\n4,60\n");
		core.engine.FlowEngine engine = new core.engine.FlowEngine(
				core.engine.RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry registry = new ToolRegistry();
		AgentDrafts drafts = new AgentDrafts(engine);
		AgentTools.install(registry, engine, drafts, workDir,
				() -> new core.model.RequirementThread("t", List.of()), () -> java.util.Set.of());

		List<String> askedModels = new java.util.concurrent.CopyOnWriteArrayList<>();
		AgentLoop loop = new AgentLoop(request -> {
			askedModels.add(request.model());
			return Provider.Response.text("answered");
		}, registry, "budget-model", () -> List.of(), 4000);

		loop.run("hello");
		assertEquals("budget-model", askedModels.get(0), "the startup model");

		// the dialog's save path: the catalog's active model applies live
		loop.setModel("glm-5.3-flash");
		loop.run("hello again");

		assertEquals("glm-5.3-flash", askedModels.get(1),
				"the next turn already uses the saved model - the provider never sees "
						+ "the demo name again");
	}
}
