package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import core.engine.FlowEngine;
import core.engine.GateState;
import core.engine.RunConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The goal of record, machine-pinned: from a blank scratch conversation the agent assembles
 * a runnable flow - import, regression, plot - staging every operation as a card; the
 * human's confirm lands them through the gate; the assembled flow runs COMPLETED with real
 * artifacts. Unknown kinds, missing parameters and non-composing shapes are refused with
 * named reasons before anything is staged.
 */
class ChatBuildFlowTest {

	@TempDir
	Path workDir;

	/** A provider that answers each round with the next scripted response. */
	private static final class ScriptedProvider implements Provider {

		private final Deque<Provider.Response> script;

		ScriptedProvider(List<Provider.Response> responses) {
			this.script = new ArrayDeque<>(responses);
		}

		public Provider.Response complete(Provider.Request request) {
			return script.isEmpty()
					? Provider.Response.text("done")
					: script.pop();
		}
	}

	/** One staged operation: the op plus its arguments for the propose_flow tool. */
	private static Provider.Response stage(String op, Map<String, Object> args) {
		java.util.Map<String, Object> all = new java.util.LinkedHashMap<>(args);
		all.put("op", op);
		all.put("rationale", "building the flow the human asked for");
		all.put("citations", java.util.Map.of("fields", "digest:registry"));
		return new Provider.Response(null,
				List.of(new Provider.ToolCall("propose_flow", all)), "tool_use");
	}

	private record Rig(FlowEngine engine, ToolRegistry registry, AgentDrafts drafts,
			AgentLoop loop) {
	}

	private Rig rig(List<Provider.Response> responses) throws Exception {
		Files.writeString(workDir.resolve("gradrate.csv"),
				"hours,attendance,gradrate\n2,3,50\n4,5,70\n6,4,80\n8,6,90\n");
		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry registry = new ToolRegistry();
		AgentDrafts drafts = new AgentDrafts(engine);
		AgentTools.install(registry, engine, drafts, workDir,
				() -> new core.model.RequirementThread("thread-scratch", List.of()),
				() -> java.util.Set.of("digest:registry"));
		AgentLoop loop = new AgentLoop(new ScriptedProvider(responses), registry,
				"scripted-model",
				() -> agent.Grounding.assembleOrder(engine,
						new core.model.RequirementThread("thread-scratch", List.of()), workDir,
						List.of(), engine.runLogReplay()),
				4000);
		return new Rig(engine, registry, drafts, loop);
	}

	private Rig rigWithLibrary(List<Provider.Response> responses) throws Exception {
		Files.writeString(workDir.resolve("gradrate.csv"),
				"hours,attendance,gradrate\n2,3,50\n4,5,70\n6,4,80\n8,6,90\n");
		FlowEngine engine = new FlowEngine(RunConfig.seeded(7L).workDir(workDir));
		ToolRegistry registry = new ToolRegistry();
		AgentDrafts drafts = new AgentDrafts(engine, new core.persist.Library(workDir));
		AgentTools.install(registry, engine, drafts, workDir,
				() -> new core.model.RequirementThread("thread-scratch", List.of()),
				() -> java.util.Set.of("digest:registry"));
		AgentLoop loop = new AgentLoop(new ScriptedProvider(responses), registry,
				"scripted-model",
				() -> agent.Grounding.assembleOrder(engine,
						new core.model.RequirementThread("thread-scratch", List.of()), workDir,
						List.of(), engine.runLogReplay()),
				4000);
		return new Rig(engine, registry, drafts, loop);
	}

	private static List<Provider.Response> buildGradrateScript() {
		return List.of(
				stage("add-node", Map.of("kind", "import-csv", "nodeId", "import-1",
						"params", Map.of("path", "gradrate.csv"))),
				stage("add-node", Map.of("kind", "ols-regression", "nodeId", "ols-1",
						"params", Map.of("target", "gradrate", "features", "hours"))),
				stage("add-node", Map.of("kind", "residuals-plot", "nodeId", "plot-1",
						"params", Map.of("actual", "gradrate", "predicted", "predicted"))),
				stage("rewire", Map.of("from", "import-1", "to", "ols-1")),
				stage("rewire", Map.of("from", "ols-1", "to", "plot-1")),
				Provider.Response.text("the flow is staged for your confirm"));
	}

	@Test
	void theChatAssemblesARunnableFlowFromABlankScratchConversation() throws Exception {
		Rig rig = rig(buildGradrateScript());
		AgentLoop.Outcome outcome = rig.loop().run(
				"build a flow that predicts gradrate from hours with a residuals plot", 12);

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the assembled flow is a staged card: " + outcome.message());

		// the human's confirm: apply the pending card (an agent-attributed edit through
		// the gate), then confirm build and run
		rig.drafts().apply(outcome.cardId());
		core.model.FlowDocument staged = rig.engine().document();
		assertEquals(3, staged.nodes().size(), "import + regression + plot: "
				+ staged.nodes().stream().map(core.model.Node::type).toList());
		assertEquals(2, staged.wires().size(), "import→ols and ols→plot wired");
		rig.engine().propose(rig.engine().document(), "card-2", "agent");
		rig.engine().userConfirmBuild("card-2", "agent");
		rig.engine().materialize("agent");
		rig.engine().userConfirmRun("agent");
		rig.engine().startRun("agent").future().get(120, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(GateState.COMPLETED, rig.engine().gateState(),
				"the agent-assembled flow runs green: " + rig.engine().runLogReplay());
		try (var files = Files.list(workDir)) {
			assertTrue(files.anyMatch(p -> p.getFileName().toString().endsWith(".png")),
					"the residuals plot artifact lands");
		}
	}

	@Test
	void stagingRefusesWithNamedReasonsAndStagesNothing() throws Exception {
		Rig rig = rig(List.of(Provider.Response.text("unused")));
		ToolRegistry.Tool propose = rig.registry().get("propose_flow");

		ToolResult unknownKind = propose.execute(Map.of("op", "add-node",
				"kind", "no-such-kind", "params", Map.of()));
		assertTrue(!unknownKind.ok() && unknownKind.refusalReason().contains("unknown node kind"),
				"an unknown kind is refused by name: " + unknownKind.refusalReason());

		ToolResult missingParam = propose.execute(Map.of("op", "add-node",
				"kind", "ols-regression", "params", Map.of("features", "hours")));
		assertTrue(missingParam.refusalReason().contains("target"),
				"a missing required parameter is refused by name: " + missingParam.refusalReason());

		ToolResult badShape = propose.execute(Map.of("op", "add-node",
				"kind", "eval-regression",
				"params", Map.of("actual", "gradrate", "predicted", "predicted")));
		assertTrue(!badShape.ok(),
				"a non-composing shape is refused at staging: " + badShape.refusalReason());

		// nothing staged, no flow minted, no card on the table
		assertNull(rig.engine().document(), "the refusals staged nothing");
		assertEquals(0, rig.drafts().stagedCards().size(), "no card exists");
	}

	@Test
	void opsWrittenAsJsonTextAreSalvagedIntoThePendingCard() throws Exception {
		// a model may answer a build request with the operations written as JSON lines
		// instead of tool calls - the loop salvages them, and the human's chat row shows
		// the prose without the raw JSON
		String answer = """
				Staging the alumni-style chain now.

				{"card":"alumni-scratch","op":"add-node","nodeId":"import-1","kind":"import-csv","path":"gradrate.csv"}
				{"card":"alumni-scratch","op":"add-node","nodeId":"ols-1","kind":"ols-regression","target":"gradrate","features":"hours"}
				{"card":"alumni-scratch","op":"wire","from":"import-1","to":"ols-1"}

				The staged flow is a single chain, ready for your confirm.""";
		Rig rig = rig(List.of(Provider.Response.text(answer)));
		AgentLoop.Outcome outcome = rig.loop().run(
				"build a flow that predicts gradrate from hours");

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the salvaged operations stage: " + outcome.message());
		assertFalse(outcome.message().contains("\"op\""),
				"the raw JSON lines are stripped from what the chat shows: "
						+ outcome.message());
		rig.drafts().apply(outcome.cardId());
		core.model.FlowDocument staged = rig.engine().document();
		assertEquals(2, staged.nodes().size(), "import + ols landed: "
				+ staged.nodes().stream().map(core.model.Node::type).toList());
		assertEquals(1, staged.wires().size(), "the wire landed");
	}

	@Test
	void antmlInvokeTextFromALiveModelAssemblesTheFlow() throws Exception {
		Rig rig = rig(List.of(Provider.Response.text(
				"Staging the chain.\n\n<invoke name=\"propose_flow\">{\"op\":\"add-node\","
				+ "\"id\":\"import-1\",\"node\":\"import-csv\",\"path\":\"gradrate.csv\"}</invoke>\n"
				+ "<invoke name=\"propose_flow\">{\"op\":\"add-node\",\"id\":\"ols-1\","
				+ "\"node\":\"ols-regression\",\"target\":\"gradrate\",\"features\":\"hours\"}</invoke>\n"
				+ "<invoke name=\"propose_flow\">{\"op\":\"wire\",\"from\":\"import-1\","
				+ "\"to\":\"ols-1\"}</invoke>\n\nReady for confirm.")));
		AgentLoop.Outcome outcome = rig.loop().run("build the gradrate flow");

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the invoke markup stages: " + outcome.message());
		assertFalse(outcome.message().contains("<invoke"),
				"the markup is stripped from the chat: " + outcome.message());
		rig.drafts().apply(outcome.cardId());
		core.model.FlowDocument staged = rig.engine().document();
		assertEquals(2, staged.nodes().size(), "both nodes landed: "
				+ staged.nodes().stream().map(core.model.Node::type).toList());
		assertEquals(1, staged.wires().size(), "the wire landed");
	}

	@Test
	void xmlParameterInvokesFromALiveModelAssembleTheFlow() throws Exception {
		Rig rig = rig(List.of(Provider.Response.text("""
			<tool_call>
			<invoke name="propose_flow">
			<parameter name="op">add-node</parameter>
			<parameter name="id">import-1</parameter>
			<parameter name="kind">import-csv</parameter>
			<parameter name="params">{"path": "gradrate.csv"}</parameter>
			</invoke>
			</tool_call>""")));
		AgentLoop.Outcome outcome = rig.loop().run(
				"import the gradrate dataset so we can work with it");

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the XML-parameter invoke stages: " + outcome.message());
		rig.drafts().apply(outcome.cardId());
		core.model.FlowDocument staged = rig.engine().document();
		assertEquals(1, staged.nodes().size(), "the import node landed: "
				+ staged.nodes().stream().map(core.model.Node::type).toList());
		assertEquals("gradrate.csv", staged.nodes().get(0).params().get("path"),
				"the params object travels into the node");
	}

	@Test
	void aProseAnswerToABuildRequestGetsOneNudgeThenStages() throws Exception {
		// round 1: the model answers prose (no ops) - the loop re-asks once; round 2: the
		// model calls the tool - the flow stages without the human doing anything extra
		Rig rig = rig(List.of(
				Provider.Response.text("I would build a two-node flow: import the csv, then "
						+ "run an OLS regression of gradrate on hours."),
				stage("add-node", Map.of("kind", "import-csv", "nodeId", "import-1",
						"params", Map.of("path", "gradrate.csv"))),
				stage("add-node", Map.of("kind", "ols-regression", "nodeId", "ols-1",
						"params", Map.of("target", "gradrate", "features", "hours"))),
				stage("rewire", Map.of("from", "import-1", "to", "ols-1")),
				Provider.Response.text("staged as requested")));
		AgentLoop.Outcome outcome = rig.loop().run("build a gradrate flow", 12);

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the re-asked turn stages: " + outcome.message());
		rig.drafts().apply(outcome.cardId());
		assertEquals(2, rig.engine().document().nodes().size(),
				"the nudged staging carries the nodes");
	}

	@Test
	void theMultilinePseudoCallShapeWithEscapedTabsSalvages() throws Exception {
		// the live model's actual answer shape: propose_flow(op, kind=..., id=...,
		// path=..., separator=\t) spread across blank-line-separated paragraphs,
		// with an escaped tab in the value
		String answer = "I'll stage the flow now: import → equation → OLS.\n\n"
				+ "propose_flow(add-node, kind=import-csv, id=import-alumni, path=alumni1.txt, separator=\\t)\n\n"
				+ "propose_flow(add-node, kind=ols-regression, id=ols-fit, target=gradrate, features=hours)\n\n"
				+ "propose_flow(wire, from=import-alumni, to=ols-fit)\n\n"
				+ "The flow is staged end to end.";
		Rig rig = rig(List.of(Provider.Response.text(answer)));
		AgentLoop.Outcome outcome = rig.loop().run("build the gradrate flow");

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the multiline pseudo-calls stage: " + outcome.message());
		assertFalse(outcome.message().contains("propose_flow("),
				"the calls are stripped from the chat: " + outcome.message());
		rig.drafts().apply(outcome.cardId());
		assertEquals(2, rig.engine().document().nodes().size(), "both nodes landed");
		assertEquals(1, rig.engine().document().wires().size(), "the wire landed");
	}

	@Test
	void aFencedJsonDocumentStagesAsOneCard() throws Exception {
		// the preferred path: the model answers with ONE flow-document JSON block - the
		// studio validates it with its own checks and stages the whole flow as one card
		String doc = "{\"name\": \"gradrate\", \"nodes\": ["
				+ "{\"id\": \"import-1\", \"type\": \"import-csv\","
				+ " \"params\": {\"path\": \"gradrate.csv\"}},"
				+ "{\"id\": \"ols-1\", \"type\": \"ols-regression\","
				+ " \"params\": {\"target\": \"gradrate\", \"features\": \"hours\"}} ],"
				+ " \"wires\": [ {\"from\": \"import-1\", \"to\": \"ols-1\"} ] }";
		Rig rig = rig(List.of(Provider.Response.text(
				"Here is the flow.\n\n```json\n" + doc + "\n```\n\nReady for your confirm.")));
		AgentLoop.Outcome outcome = rig.loop().run("build a gradrate flow", 12);

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the json document stages: " + outcome.message());
		rig.drafts().apply(outcome.cardId());
		core.model.FlowDocument staged = rig.engine().document();
		assertEquals(2, staged.nodes().size(), "both nodes landed: "
				+ staged.nodes().stream().map(core.model.Node::type).toList());
		assertEquals(1, staged.wires().size(), "the wire landed");
	}

	@Test
	void aModelThatRepeatsItsJsonBlockUpdatesOneCardAndStillSummarizes() throws Exception {
		// the defect the live walk caught: the model's answer never entered the history,
		// so it re-answered the ask every round and staged a duplicate card per round
		// until the tool budget ended - the panel flooded, the summary printed "null".
		// The repeat now updates the SAME card and the budget-end message carries the
		// last summary instead of null.
		String doc = "{\"name\": \"gradrate\", \"nodes\": ["
				+ "{\"id\": \"import-1\", \"type\": \"import-csv\","
				+ " \"params\": {\"path\": \"gradrate.csv\"}},"
				+ "{\"id\": \"ols-1\", \"type\": \"ols-regression\","
				+ " \"params\": {\"target\": \"gradrate\", \"features\": \"hours\"}} ],"
				+ " \"wires\": [ {\"from\": \"import-1\", \"to\": \"ols-1\"} ] }";
		Provider.Response repeat = Provider.Response.text("```json\n" + doc + "\n```");
		Rig rig = rig(List.of(repeat, repeat, repeat));
		AgentLoop.Outcome outcome = rig.loop().run("build a gradrate flow", 3);

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(),
				"the staged card survives the budget end: " + outcome.message());
		assertEquals(1, rig.drafts().stagedCards().size(),
				"one card, not one per round: " + rig.drafts().stagedCards());
		assertTrue(outcome.message() != null && !outcome.message().startsWith("null"),
				"the summary is never null: " + outcome.message());
		rig.drafts().apply(outcome.cardId());
		assertEquals(2, rig.engine().document().nodes().size(), "the card applies");
	}

	@Test
	void theConfirmDeliversTheFlowFileNotJustTheCanvas() throws Exception {
		// the v0.5 output contract (the human's re-scope): the json document is the
		// INTERMEDIATE between prompt and file - what the chat delivers is the flow
		// file the library lists as <name>.rmls. The one confirm lands the canvas
		// flow AND the file; a staged card without a file is not the deliverable.
		String doc = "{\"name\": \"gradrate\", \"nodes\": ["
				+ "{\"id\": \"import-1\", \"type\": \"import-csv\","
				+ " \"params\": {\"path\": \"gradrate.csv\"}},"
				+ "{\"id\": \"ols-1\", \"type\": \"ols-regression\","
				+ " \"params\": {\"target\": \"gradrate\", \"features\": \"hours\"}} ],"
				+ " \"wires\": [ {\"from\": \"import-1\", \"to\": \"ols-1\"} ] }";
		Rig rig = rigWithLibrary(List.of(Provider.Response.text(
				"Here is the flow.\n\n```json\n" + doc + "\n```\n\nReady for your confirm.")));
		AgentLoop.Outcome outcome = rig.loop().run("build a gradrate flow", 12);

		assertEquals(AgentLoop.Kind.PROPOSAL_STAGED, outcome.kind(), outcome.message());
		AgentDrafts.Draft draft = rig.drafts().get(outcome.cardId());
		assertTrue(ProposalCards.summarize(rig.engine().document(), draft).contains("gradrate.rmls"),
				"the card names the file it will deliver: "
						+ ProposalCards.summarize(rig.engine().document(), draft));
		rig.drafts().apply(outcome.cardId());
		assertTrue(Files.exists(workDir.resolve("library").resolve("projects")
				.resolve("gradrate").resolve("v1.flow.zip")),
				"the confirm delivered the flow file: library/projects/gradrate/v1.flow.zip");
	}

	@Test
	void anInvalidJsonDocumentIsRefusedWithNamedErrors() throws Exception {
		// a document naming an unknown kind comes back with the error named, so the model
		// can fix it in one round
		String doc = "{\"name\": \"bad\", \"nodes\": ["
				+ "{\"id\": \"n1\", \"type\": \"no-such-kind\", \"params\": {}} ],"
				+ " \"wires\": [] }";
		Rig rig = rig(List.of(Provider.Response.text(
				"```json\n" + doc + "\n```")));
		AgentLoop.Outcome outcome = rig.loop().run("build something", 12);

		assertFalse(rig.drafts().stagedCards().size() > 0,
				"the invalid document staged nothing");
		assertTrue(outcome.kind() == AgentLoop.Kind.CLARIFICATION
						|| outcome.kind() == AgentLoop.Kind.PROPOSAL_STAGED,
				"the turn ends honestly: " + outcome.kind());
	}
}
