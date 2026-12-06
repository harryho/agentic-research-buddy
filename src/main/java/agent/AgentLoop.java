package agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The agent loop: ground once per turn, call the provider with native tools, execute tool
 * calls against the registry, and stop at a staged card, a clarification question, or a
 * refusal - all typed outcomes. Provider failures degrade, never crash: the studio stays
 * usable and the outcome says so.
 */
public class AgentLoop {

	private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
			new com.fasterxml.jackson.databind.ObjectMapper();

	public enum Kind {
		PROPOSAL_STAGED, CLARIFICATION, DEGRADED, STOPPED
	}

	public record Outcome(Kind kind, String cardId, String message, int providerRounds,
			String model) {
	}

	/** Set by the studio's stop control: the turn ends at the next round boundary. */
	public volatile boolean stopRequested;

	private volatile Provider provider;

	private final ToolRegistry registry;

	private volatile String model;

	private final Supplier<List<Grounding.Source>> groundingOrder;

	private final int groundingBudgetChars;

	/**
	 * Swaps the provider in place: the human saves a new model setup and the chat talks to
	 * it from the next turn, without rebuilding the loop or restarting the studio.
	 */
	public void setProvider(Provider provider) {
		this.provider = provider;
	}

	public AgentLoop(Provider provider, ToolRegistry registry, String model,
			Supplier<List<Grounding.Source>> groundingOrder, int groundingBudgetChars) {
		this.provider = provider;
		this.registry = registry;
		this.model = model;
		this.groundingOrder = groundingOrder;
		this.groundingBudgetChars = groundingBudgetChars;
	}

	public Outcome run(String userMessage) {
		return run(userMessage, 12);
	}

	/** Read-only view of the tool specs - the adapter wire-format tests use the same source. */
	public List<Map<String, Object>> toolsForShapeTest() {
		return registry.schemas();
	}

	/** Swaps the model in place: a saved catalog selection applies without a restart. */
	public void setModel(String chosen) {
		if (chosen != null && !chosen.isBlank()) {
			this.model = chosen;
		}
	}

	/**
	 * Salvages operations a model wrote as JSON lines instead of tool calls: every
	 * single-line {"..."} object carrying an "op" becomes one propose_flow argument
	 * map. "type" maps to the add-node kind; set-param and wire keep their keys; the
	 * card name is dropped (the pending card owns the conversation).
	 */
	/** Whether the prose names flow operations - the signal that it tried to build. */
	private static boolean talksAboutFlowOps(String text) {
		if (text == null) {
			return false;
		}
		String lower = text.toLowerCase(java.util.Locale.ROOT);
		return lower.contains("propose_flow")
				|| lower.contains("add-node") || lower.contains("import-csv")
				|| lower.contains("ols-regression") || lower.contains("eval-regression")
				|| lower.contains("explanation-standard") || lower.contains("residuals-plot")
				|| lower.contains("wire ") || lower.contains("flow:");
	}

	/** The first fenced ```json block in the answer, or null when there is none. */
	static String fencedJson(String text) {		if (text == null) {
			return null;
		}
		int open = text.indexOf("```json");
		if (open < 0) {
			open = text.indexOf("```JSON");
		}
		if (open < 0) {
			return null;
		}
		int bodyStart = text.indexOf('\n', open);
		if (bodyStart < 0) {
			return null;
		}
		int close = text.indexOf("```", bodyStart);
		if (close < 0) {
			close = text.length();
		}
		String body = text.substring(bodyStart + 1, close).trim();
		return body.isEmpty() ? null : body;
	}

	/**
	 * Salvages the operations a model wrote instead of calling the tool: the shapes it
	 * uses in practice are
	 * <pre>
	 *   propose_flow {"operation": "add-node", "nodeId": "n1", "params": {...}}
	 *   propose_flow(op="add-node", id="n1", type="import-csv")
	 *   {"op": "add-node", "kind": "import-csv"}
	 * </pre>
	 * Every one of them becomes one propose_flow argument map, with the model's own
	 * argument names kept - the tool aliases them.
	 */
	static List<Map<String, Object>> salvageOps(String text) {
		if (text == null) {
			return List.of();
		}
		List<Map<String, Object>> ops = new ArrayList<>();
		for (Map<String, Object> args : salvageInvokeXml(text)) {
			ops.add(normalizeOp(args));
		}
		for (Map<String, Object> args : salvageToolCalls(text)) {
			ops.add(normalizeOp(args));
		}
		for (Map<String, Object> args : salvageJsonLines(text)) {
			ops.add(normalizeOp(args));
		}
		for (Map<String, Object> args : salvagePseudoCalls(text)) {
			ops.add(normalizeOp(args));
		}
		return ops;
	}

	/** The tool calls a model wrote as text: a tool name followed by args. */
	/**
	 * Salvages the XML-parameter invoke dialect some models emit as text: an
	 * <invoke name="propose_flow"> block of named parameters. Each parameter becomes
	 * an argument; values that parse as JSON keep their structure (a params object,
	 * numbers). The op parameter carries the operation.
	 */
	static List<Map<String, Object>> salvageInvokeXml(String text) {
		if (text == null || !text.contains("<invoke")) {
			return List.of();
		}
		List<Map<String, Object>> ops = new ArrayList<>();
		java.util.regex.Matcher invoke = java.util.regex.Pattern
				.compile("<invoke\\s+name=\"([A-Za-z0-9_-]+)\">([\\s\\S]*?)</invoke>")
				.matcher(text);
		while (invoke.find()) {
			Map<String, Object> args = new java.util.LinkedHashMap<>();
			java.util.regex.Matcher parameter = java.util.regex.Pattern
					.compile("<parameter\\s+name=\"([A-Za-z0-9_-]+)\">([\\s\\S]*?)</parameter>")
					.matcher(invoke.group(2));
			while (parameter.find()) {
				args.put(parameter.group(1), parseJsonOr(parameter.group(2).trim()));
			}
			if (args.containsKey("op")) {
				ops.add(args);
			}
		}
		return ops;
	}

	/** The value as JSON when it parses; otherwise the raw text. */
	private static Object parseJsonOr(String raw) {
		String trimmed = raw == null ? "" : raw.trim();
		if (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("\"")) {
			try {
				return MAPPER.readValue(trimmed, Object.class);
			} catch (Exception notJson) {
				return raw;
			}
		}
		return raw;
	}

	private static List<Map<String, Object>> salvageToolCalls(String text) {
		List<Map<String, Object>> ops = new ArrayList<>();
		int at = 0;
		while (at < text.length()) {
			int name = text.indexOf("propose_flow", at);
			if (name < 0) {
				break;
			}
			int payload = name + "propose_flow".length();
			while (payload < text.length() && (Character.isWhitespace(text.charAt(payload))
					|| text.charAt(payload) == '"' || text.charAt(payload) == '>'
					|| text.charAt(payload) == '\'')) {
				payload++;
			}
			Map<String, Object> args = null;
			if (payload < text.length() && text.charAt(payload) == '{') {
				int end = balancedEnd(text, payload);
				if (end > 0) {
					args = parseJson(text.substring(payload, end + 1));
					at = end + 1;
				} else {
					at = payload + 1;
				}
			} else if (payload < text.length() && text.charAt(payload) == '(') {
				int end = text.indexOf(')', payload);
				if (end > 0) {
					args = parsePairs(text.substring(payload + 1, end));
					at = end + 1;
				} else {
					at = payload + 1;
				}
			} else {
				at = payload;
			}
			if (args == null) {
				continue;
			}
			if (!args.containsKey("op")) {
				// the model may write the operation as the first positional word
				String body = text.substring(payload, at).trim();
				String first = body.split(",")[0].trim();
				if (!first.isEmpty() && !first.contains("=")) {
					args.put("op", first);
				}
			}
			if (args.containsKey("op")) {
				ops.add(args);
			}
		}
		return ops;
	}

	/** A single-line JSON object carrying an op. */
	private static List<Map<String, Object>> salvageJsonLines(String text) {
		List<Map<String, Object>> ops = new ArrayList<>();
		for (String line : text.split("\n")) {
			String trimmed = line.trim();
			if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
				continue;
			}
			Map<String, Object> parsed = parseJson(trimmed);
			if (parsed != null && parsed.containsKey("op")) {
				ops.add(parsed);
			}
		}
		return ops;
	}

	/** The end index of the JSON object that starts at the given index. */
	private static int balancedEnd(String text, int start) {
		int depth = 0;
		boolean inString = false;
		for (int i = start; i < text.length(); i++) {
			char c = text.charAt(i);
			if (inString) {
				if (c == '"' && (i == 0 || text.charAt(i - 1) != '\\')) {
					inString = false;
				}
				continue;
			}
			if (c == '"') {
				inString = true;
			} else if (c == '{') {
				depth++;
			} else if (c == '}') {
				depth--;
				if (depth == 0) {
					return i;
				}
			}
		}
		return -1;
	}

	private static Map<String, Object> parseJson(String json) {
		try {
			return MAPPER.readValue(json,
					new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { });
		} catch (Exception notJson) {
			return null;
		}
	}

	/** The model's own names become ours: operation -> op, type -> kind, id -> nodeId. */
	private static Map<String, Object> normalizeOp(Map<String, Object> raw) {
		Map<String, Object> args = new java.util.LinkedHashMap<>(raw);
		if (args.containsKey("operation") && !args.containsKey("op")) {
			args.put("op", args.get("operation"));
		}
		args.remove("operation");
		args.remove("card");
		Object nested = args.get("params");
		if (nested instanceof Map<?, ?> params) {
			for (Map.Entry<?, ?> entry : params.entrySet()) {
				args.putIfAbsent(String.valueOf(entry.getKey()), entry.getValue());
			}
		}
		return args;
	}

	/**
	 * Salvages operations a model writes as pseudo-call text: propose_flow(op="add-node",
	 * id="import-1", type="import-csv") and its set-param/wire variants. The model's own
	 * argument names are kept - the tool aliases them.
	 */
	static List<Map<String, Object>> salvagePseudoCalls(String text) {
		if (text == null) {
			return List.of();
		}
		List<Map<String, Object>> ops = new ArrayList<>();
		int at = text.indexOf("propose_flow(");
		while (at >= 0) {
			int open = at + "propose_flow(".length();
			int close = text.indexOf(')', open);
			if (close < 0) {
				break;
			}
			Map<String, Object> args = parsePairs(text.substring(open, close));
			if (!args.containsKey("op") && !args.containsKey("operation")) {
				// the model writes the operation as the first positional word:
				// propose_flow(add-node, kind=..., ...) - not as a pair
				String body = text.substring(open, close).trim();
				String first = body.split(",")[0].trim();
				if (!first.contains("=")) {
					args.put("op", first);
				}
			}
			if (args.containsKey("op") || args.containsKey("operation")) {
				ops.add(args);
			}
			at = text.indexOf("propose_flow(", close);
		}
		return ops;
	}

	/** The name="value" pairs of a pseudo-call's argument list. */
	private static Map<String, Object> parsePairs(String body) {
		Map<String, Object> args = new java.util.LinkedHashMap<>();
		int at = 0;
		while (at < body.length()) {
			int equals = body.indexOf('=', at);
			if (equals < 0) {
				break;
			}
			int nameEnd = equals;
			while (nameEnd > at && Character.isWhitespace(body.charAt(nameEnd - 1))) {
				nameEnd--;
			}
			int nameStart = nameEnd;
			while (nameStart > at && isNameChar(body.charAt(nameStart - 1))) {
				nameStart--;
			}
			String name = body.substring(nameStart, nameEnd).trim();
			int valueAt = equals + 1;
			while (valueAt < body.length() && Character.isWhitespace(body.charAt(valueAt))) {
				valueAt++;
			}
			if (valueAt >= body.length()) {
				break;
			}
			String value;
			if (body.charAt(valueAt) == '"') {
				int end = body.indexOf('"', valueAt + 1);
				if (end < 0) {
					break;
				}
				value = body.substring(valueAt + 1, end);
				valueAt = end + 1;
			} else {
				int end = valueAt;
				while (end < body.length() && body.charAt(end) != ',' && body.charAt(end) != ')') {
					end++;
				}
				value = body.substring(valueAt, end).trim();
				valueAt = end;
			}
			if (!name.isEmpty()) {
				args.put(name, value);
			}
			at = valueAt;
		}
		return args;
	}

	private static boolean isNameChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}

	/** The displayed answer: the salvaged operations removed, the prose kept. */
	static String stripOpLines(String text, List<Map<String, Object>> salvaged) {
		String result = text;
		for (Map<String, Object> op : salvaged) {
			// strip by op presence rather than exact text: models reflow their own JSON
			result = result.replaceAll("\\{[^{}\n]*\"op\"[^{}\n]*\\}(:?)", "");
		}
		// the wrappers a model writes around its operations go too - the chat shows what
		// was accomplished, not the wire dialect it arrived in
		result = result.replaceAll("(?s)<invoke[^>]*>.*?</invoke>", "");
		result = result.replaceAll("(?m)^\\s*</?invoke[^>]*>\\s*$", "");
		result = removePseudoCalls(result);
		return result.replaceAll("(?m)^\\s*$[\r\n]+", "").trim();
	}

	/** Removes every propose_flow(...) / propose_flow{...} call from the displayed text. */
	private static String removePseudoCalls(String text) {
		StringBuilder out = new StringBuilder();
		int at = 0;
		while (at < text.length()) {
			int start = text.indexOf("propose_flow", at);
			if (start < 0) {
				out.append(text, at, text.length());
				break;
			}
			out.append(text, at, start);
			int payload = start + "propose_flow".length();
			while (payload < text.length() && Character.isWhitespace(text.charAt(payload))) {
				payload++;
			}
			if (payload < text.length() && text.charAt(payload) == '{') {
				int end = balancedEnd(text, payload);
				if (end > 0) {
					at = end + 1;
					continue;
				}
				out.append(text, start, text.length());
				break;
			}
			if (payload < text.length() && text.charAt(payload) == '(') {
				int close = text.indexOf(')', payload);
				if (close > 0) {
					at = close + 1;
					continue;
				}
				out.append(text, start, text.length());
				break;
			}
			at = payload;
		}
		return out.toString();
	}

	public Outcome run(String userMessage, int maxRounds) {
		stopRequested = false;
		Grounding.Assembled grounding = Grounding.assemble(groundingBudgetChars, groundingOrder.get());
		List<Provider.Turn> turns = new ArrayList<>();
		turns.add(Provider.Turn.of("system",
				"You are the flow-building agent of a research studio. When the human asks "
				+ "you to create or change a flow, answer with ONE fenced ```json code block "
				+ "holding the COMPLETE flow document, exactly in the shape the "
				+ "\"flow-json-schema\" grounding source defines: name, nodes (id, type, "
				+ "params), wires (from, to). The studio validates the document with its own "
				+ "checks and stages it as one card; if validation names errors, fix them all "
				+ "and answer with one corrected ```json block.\n"
				+ "Alternatively you may call the propose_flow tool once per operation "
				+ "(add-node, wire, set-param, delete) on the SAME pending card - but the JSON "
				+ "document is preferred: one block, one card, one confirm.\n"
				+ "Answer with plain text only to ask for information you are missing, or to "
				+ "discuss analysis without changing a flow."));
		turns.add(Provider.Turn.of("user", userMessage));
		turns.add(Provider.Turn.of("system", grounding.text()));
		String pendingCard = null;
		String pendingSummary = null;
		int reAsk = 0;
		for (int round = 0; round < maxRounds; round++) {
			Provider.Response response;
			try {
				response = provider.complete(new Provider.Request(model, turns, registry.schemas()));
			} catch (Exception e) {
				return new Outcome(Kind.DEGRADED, null, "agent unreachable: " + e.getMessage(), round, model);
			}
			if (stopRequested) {
				stopRequested = false;
				String partial = pendingCard == null
						? "stopped after " + round + " round(s) - nothing was staged"
						: "stopped with a card pending your confirm";
				return new Outcome(Kind.STOPPED, pendingCard, partial, round, model);
			}
			if (response.toolCalls().isEmpty()) {
				// the preferred path: the model answered with ONE flow-document JSON block -
				// validate it with the studio's own checks and stage it as one card; named
				// errors go back to the model once for a fix
				String jsonBlock = fencedJson(response.text());
				if (jsonBlock != null) {
					ToolRegistry.Tool jsonTool = registry.get("propose_flow_json");
					if (jsonTool != null) {
						Map<String, Object> args = new java.util.LinkedHashMap<>();
						args.put("json", jsonBlock);
						if (pendingCard != null) {
							args.put("__pendingCard", pendingCard);
						}
						ToolResult result = jsonTool.execute(args);
						turns.add(Provider.Turn.of("tool", "propose_flow_json -> " + (result.ok()
								? result.summary()
								: "refused: " + result.refusalReason())));
						if (result.ok()) {
							pendingCard = String.valueOf(result.data());
							pendingSummary = result.summary();
							// the model must see its own answer: without the assistant turn it
							// re-answers the original ask next round and stages the same
							// document again, one duplicate card per round until the budget
							turns.add(Provider.Turn.of("assistant", jsonBlock));
							turns.add(Provider.Turn.of("system",
									"The flow document is staged as card " + pendingCard
											+ " and awaits the human's confirm. Do not stage it "
											+ "again. Answer now with a short plain-text summary of "
											+ "the flow for the human - no JSON."));
							continue;
						}
						if (reAsk < 2) {
							reAsk = 2;
							// the refused document goes back into the history too: the model
							// cannot fix named errors it can no longer see
							turns.add(Provider.Turn.of("assistant", jsonBlock));
							turns.add(Provider.Turn.of("system",
									"Your flow document was refused. Fix every named error and "
											+ "answer again with ONE corrected ```json block."));
							continue;
						}
					}
				}
				// the safety net: the operations a model wrote as text are salvaged and
				// executed through the same tool path, and the conversation continues
				List<Map<String, Object>> salvaged = salvageOps(response.text());
				if (!salvaged.isEmpty()) {
					// the model sees its own dialect text again - otherwise it re-answers
					// the original ask next round and the salvage loop never closes
					turns.add(Provider.Turn.of("assistant", response.text()));
					for (Map<String, Object> args : salvaged) {
						if (pendingCard != null) {
							args.put("__pendingCard", pendingCard);
						}
						// the model's full answer (with its cited prose) is already in the
						// thread as the record; the operations are its mechanical restatement
						args.put("__salvagedFromText", true);
						ToolRegistry.Tool tool = registry.get("propose_flow");
						if (tool == null) {
							break;
						}
						ToolResult result = tool.execute(args);
						turns.add(new Provider.Turn("tool", "propose_flow -> " + (result.ok()
								? result.summary()
								: "refused: " + result.refusalReason()), List.of()));
						if (result.ok() && pendingCard == null) {
							pendingCard = String.valueOf(result.data());
						}
					}
					continue;
				}
				// a prose answer that TALKS about flow operations gets ONE push-back: the
				// model is told its text staged nothing. Plain prose (a clarification, an
				// analysis question) is an honest answer and is not nudged.
				if (reAsk == 0 && pendingCard == null && talksAboutFlowOps(response.text())) {
					reAsk = 1;
					turns.add(Provider.Turn.of("assistant", response.text()));
					turns.add(Provider.Turn.of("system",
							"Your answer staged nothing - the human cannot read operations "
									+ "from text. Call the propose_flow tool now, once per "
									+ "operation, with the arguments named in this turn."));
					continue;
				}
				if (pendingCard != null) {
					return new Outcome(Kind.PROPOSAL_STAGED, pendingCard,
							response.text(), round + 1, model);
				}
				return new Outcome(Kind.CLARIFICATION, null, response.text(), round + 1, model);
			}
			for (Provider.ToolCall call : response.toolCalls()) {
				ToolRegistry.Tool tool = registry.get(call.name());
				if (tool != null && pendingCard != null
						&& (call.name().equals("propose_flow") || call.name().equals("propose_diagnosis")
								|| call.name().equals("propose_flow_json"))) {
					// keep the conversation's operations on ONE pending card: the human
					// confirms the assembled result, not every intermediate step
					Map<String, Object> args = new java.util.LinkedHashMap<>(call.args());
					args.put("__pendingCard", pendingCard);
					call = new Provider.ToolCall(call.name(), args);
				}
				ToolResult result = tool == null ? ToolResult.refused("unknown tool: " + call.name())
						: tool.execute(call.args());
				turns.add(new Provider.Turn("tool", call.name() + " -> " + (result.ok()
						? result.summary()
						: "refused: " + result.refusalReason()), List.of()));
				if (result.ok() && call.name().equals("propose_flow")) {
					pendingCard = String.valueOf(result.data());
					pendingSummary = result.summary();
				}
				if (result.ok() && call.name().equals("propose_diagnosis")) {
					return new Outcome(Kind.PROPOSAL_STAGED, String.valueOf(result.data()), result.summary(),
							round + 1, model);
				}
			}
		}
		if (pendingCard != null) {
			return new Outcome(Kind.PROPOSAL_STAGED, pendingCard,
					pendingSummary + " (the tool budget ended the staging)", maxRounds, model);
		}
		return new Outcome(Kind.CLARIFICATION, null,
				"tool budget exhausted; answer the pending question or adjust the request", maxRounds, model);
	}
}
