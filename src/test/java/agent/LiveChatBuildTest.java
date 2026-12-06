package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.FlowEngine;
import core.engine.GateState;
import core.engine.RunConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The live leg: the human's prompt, the real z.ai endpoint, the real model - and the flow
 * the agent staged must build and run green. The key comes from the environment (never from
 * the repo), so the leg is skipped when it is absent.
 */
class LiveChatBuildTest {

	@TempDir
	Path workDir;

	/** The prompt the human typed, verbatim. */
	private static final String HUMAN_PROMPT = """
			Create a scratch flow like the alumni study: import alumni1.txt (tab-separated),
			declare the equation AlumniGivingRate ~ StudentFacultyRatio, fit an OLS regression of
			AlumniGivingRate on StudentFacultyRatio, evaluate it with adjusted R2 and coefficient
			p-values, add the standard regression explanation, and wire everything in that order.
			""";

	@Test
	void theLiveModelStagesABuildableFlowFromTheHumansPrompt() throws Exception {
		String key = System.getenv("ZAI_API_KEY");
		org.junit.jupiter.api.Assumptions.assumeTrue(key != null && !key.isBlank(),
				"the live leg runs only when ZAI_API_KEY is in the environment");

		// the studio's own dataset, so the flow can really run
		Files.copy(Path.of("src/main/resources/demo/data/alumni1.txt"), workDir.resolve("alumni1.txt"));

		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry registry = new ToolRegistry();
		core.persist.Library library = new core.persist.Library(workDir);
		AgentDrafts drafts = new AgentDrafts(engine, library);
		AgentTools.install(registry, engine, drafts, workDir,
				() -> new core.model.RequirementThread("thread-scratch", List.of()),
				() -> java.util.Set.of("digest:registry", "schema:alumni1.txt"));
		AnthropicMessagesProvider provider = new AnthropicMessagesProvider(
				"https://api.z.ai/api/anthropic", key, ModelCatalog.RETRY_TRANSIENT, 8192);
		AgentLoop loop = new AgentLoop(provider, registry, "glm-5.3-flash",
				() -> Grounding.assembleOrder(engine,
						new core.model.RequirementThread("thread-scratch", List.of()), workDir,
						List.of("alumni1.txt"), engine.runLogReplay()),
				32000);

		AgentLoop.Outcome outcome = loop.run(HUMAN_PROMPT);

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the live model staged a flow: " + outcome.message());
		// the defect the human's walk caught: the loop re-staged a duplicate card per
		// round until the budget ended and the chat printed "null (...)". The panel
		// carries ONE card and the summary is the model's real answer.
		assertEquals(1, drafts.stagedCards().size(),
				"one staged card, not one per round: " + drafts.stagedCards());
		assertTrue(outcome.message() != null && !outcome.message().startsWith("null"),
				"the staged summary is readable: " + outcome.message());
		System.out.println("LIVE rounds: " + outcome.providerRounds()
				+ " · cards: " + drafts.stagedCards()
				+ " · summary: " + outcome.message());
		drafts.apply(outcome.cardId());
		core.model.FlowDocument staged = engine.document();
		// the v0.5 output contract: the chat delivers the flow FILE - the library
		// entry the panel lists as <name>.rmls; the confirm must have written it
		String flowName = staged.name().replaceAll("(?i)\\.rmls$", "");
		java.nio.file.Path delivered = workDir.resolve("library").resolve("projects")
				.resolve(flowName).resolve("v1.flow.zip");
		assertTrue(Files.exists(delivered),
				"the confirm delivered the flow file: " + delivered);
		System.out.println("LIVE delivered file: " + delivered);
		assertTrue(staged.nodes().size() >= 3,
				"the staged flow has the chain's nodes: "
						+ staged.nodes().stream().map(core.model.Node::type).toList());
		assertTrue(staged.wires().size() >= 2, "the staged flow is wired: " + staged.wires().size());

		// and the flow the model staged must really build and run green
		engine.propose(engine.document(), "card-2", "agent");
		engine.userConfirmBuild("card-2", "agent");
		engine.materialize("agent");
		engine.userConfirmRun("agent");
		engine.startRun("agent").future().get(300, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(GateState.COMPLETED, engine.gateState(),
				"the live-staged flow runs green: " + engine.runLogReplay());
	}

	/** What the live model actually answered - the evidence when the leg fails. */
	@Test
	void theLiveModelsAnswerIsReadable() throws Exception {
		String key = System.getenv("ZAI_API_KEY");
		org.junit.jupiter.api.Assumptions.assumeTrue(key != null && !key.isBlank(),
				"the live leg runs only when ZAI_API_KEY is in the environment");
		AnthropicMessagesProvider provider = new AnthropicMessagesProvider(
				"https://api.z.ai/api/anthropic", key, ModelCatalog.RETRY_OFF, 8192);
		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry registry = new ToolRegistry();
		AgentTools.install(registry, engine, new AgentDrafts(engine), workDir,
				() -> new core.model.RequirementThread("t", List.of()), () -> java.util.Set.of());
		Provider.Response response = provider.complete(new Provider.Request("glm-5.3-flash",
				List.of(Provider.Turn.of("user",
						"Call the propose_flow tool once: op=\"add-node\", id=\"import-1\", "
								+ "type=\"import-csv\", path=\"alumni1.txt\". Use the tool.")),
				registry.schemas()));
		System.out.println("LIVE answer text: " + response.text());
		System.out.println("LIVE tool calls: " + response.toolCalls());
	}
}
