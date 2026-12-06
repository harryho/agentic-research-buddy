package agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The anthropic-messages wire format behind the same Provider seam the OpenAI-compatible
 * adapter uses: system turns become the request's system field, tool specifications become
 * input_schema tool definitions, assistant tool calls become tool_use blocks, tool results
 * travel as user text, and the response's text and tool_use blocks parse back into the same
 * Response the loop consumes. The retry policy is bounded - transient failures are retried
 * at most twice (1s, 3s), then the failure surfaces to the loop's honest degradation.
 */
public class AnthropicMessagesProvider implements Provider {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final String baseUrl;

	private final String apiKey;

	private final String retry;

	private final int maxTokens;

	private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

	public AnthropicMessagesProvider(String baseUrl, String apiKey, String retry, int maxTokens) {
		this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/$", "");
		this.apiKey = apiKey == null ? "" : apiKey;
		this.retry = retry;
		this.maxTokens = maxTokens <= 0 ? 8192 : maxTokens;
	}

	@Override
	public Response complete(Request request) {
		boolean transientRetries = !ModelCatalog.RETRY_OFF.equals(retry);
		int attempts = transientRetries ? 3 : 1;
		IllegalStateException last = null;
		for (int attempt = 0; attempt < attempts; attempt++) {
			if (attempt > 0) {
				try {
					Thread.sleep(attempt == 1 ? 1000 : 3000);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw last == null ? new IllegalStateException("provider call interrupted", interrupted) : last;
				}
			}
			try {
				HttpResponse<String> response = send(request);
				int status = response.statusCode();
				if (status >= 500 && attempt < attempts - 1) {
					last = new IllegalStateException("provider " + status);
					continue;
				}
				if (status >= 400) {
					// a refusal bypasses the retry loop: waiting cannot fix a wrong key
					throw new ProviderRefusalException("provider refused (" + status + "): "
							+ response.body());
				}
				return parseResponse(response.body());
			} catch (ProviderRefusalException refusal) {
				throw refusal;
			} catch (IllegalStateException e) {
				if (attempt == attempts - 1) {
					throw e;
				}
				last = e;
			} catch (Exception network) {
				if (attempt == attempts - 1) {
					throw new IllegalStateException("provider call failed: " + network.getMessage(), network);
				}
				last = new IllegalStateException("provider call failed: " + network.getMessage(), network);
			}
		}
		throw last == null ? new IllegalStateException("provider call failed") : last;
	}

	private HttpResponse<String> send(Request request) throws Exception {
		HttpRequest http = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/messages"))
				.header("x-api-key", apiKey)
				.header("anthropic-version", "2023-06-01")
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(buildRequestBody(request, maxTokens)))
				.build();
		return client.send(http, HttpResponse.BodyHandlers.ofString());
	}

	/** The exact wire body: model, max tokens, system, grounded turns, and input_schema tools. */
	public static String buildRequestBody(Request request, int maxTokens) {
		try {
			ObjectNode body = MAPPER.createObjectNode();
			body.put("model", request.model());
			body.put("max_tokens", maxTokens);
			StringBuilder system = new StringBuilder();
			ArrayNode messages = body.putArray("messages");
			Map<String, String> toolCallIds = new HashMap<>();
			int toolSequence = 0;
			for (Turn turn : request.turns()) {
				if ("system".equals(turn.role())) {
					if (system.length() > 0) {
						system.append("\n\n");
					}
					system.append(turn.text());
					continue;
				}
				ObjectNode message = messages.addObject();
				if ("tool".equals(turn.role())) {
					message.put("role", "user");
					ArrayNode content = message.putArray("content");
					ObjectNode result = content.addObject();
					result.put("type", "text");
					result.put("text", "[tool result] " + turn.text());
					continue;
				}
				message.put("role", turn.role());
				ArrayNode content = message.putArray("content");
				if (!turn.text().isEmpty()) {
					ObjectNode text = content.addObject();
					text.put("type", "text");
					text.put("text", turn.text());
				}
				for (ToolCall call : turn.toolCalls()) {
					String id = "call_" + call.name().replaceAll("[^A-Za-z0-9_]", "") + "_" + (++toolSequence);
					toolCallIds.put(call.name(), id);
					ObjectNode use = content.addObject();
					use.put("type", "tool_use");
					use.put("id", id);
					use.put("name", call.name());
					use.set("input", MAPPER.valueToTree(call.args()));
				}
				if (content.isEmpty()) {
					ObjectNode text = content.addObject();
					text.put("type", "text");
					text.put("text", " ");
				}
			}
			if (system.length() > 0) {
				body.set("system", MAPPER.valueToTree(system.toString()));
			}
			ArrayNode tools = body.putArray("tools");
			for (Map<String, Object> tool : request.tools()) {
				ObjectNode spec = tools.addObject();
				spec.put("name", String.valueOf(tool.getOrDefault("name", "")));
				spec.put("description", String.valueOf(tool.getOrDefault("description", "")));
				Object parameters = tool.get("parameters");
				if (parameters == null) {
					parameters = tool.get("input_schema");
				}
				spec.set("input_schema", MAPPER.valueToTree(parameters == null
						? Map.of("type", "object", "properties", Map.of()) : parameters));
			}
			return MAPPER.writeValueAsString(body);
		} catch (Exception e) {
			throw new IllegalStateException("cannot serialize request", e);
		}
	}

	/**
	 * Extracts the assistant turn: the text blocks joined, and every tool_use block parsed
	 * into the same ToolCall shape the loop executes (input is the arguments object).
	 */
	public static Response parseResponse(String body) {
		try {
			JsonNode root = MAPPER.readTree(body);
			StringBuilder text = new StringBuilder();
			List<ToolCall> calls = new ArrayList<>();
			for (JsonNode block : root.path("content")) {
				String type = block.path("type").asText();
				if ("text".equals(type)) {
					if (text.length() > 0) {
						text.append("\n");
					}
					text.append(block.path("text").asText());
				} else if ("tool_use".equals(type)) {
					Map<String, Object> args = new LinkedHashMap<>();
					args.putAll(MAPPER.convertValue(block.path("input"), Map.class));
					calls.add(new ToolCall(block.path("name").asText(), args));
				}
			}
			// models trained on the antml function-calling convention sometimes write
			// their tool calls as TEXT (<invoke name="...">{...}</invoke>) instead of
			// proper tool_use blocks - parse them, and keep the markup out of the text
			// the chat would otherwise display raw
			java.util.regex.Matcher invoked = java.util.regex.Pattern
					.compile("<invoke name=\"([a-zA-Z0-9_-]+)\">(.*?)</invoke>",
							java.util.regex.Pattern.DOTALL).matcher(text.toString());
			boolean found = false;
			StringBuffer cleaned = new StringBuffer();
			while (invoked.find()) {
				found = true;
				Map<String, Object> args = new LinkedHashMap<>();
				String payload = invoked.group(2).trim();
				if (!payload.isEmpty()) {
					args.putAll(MAPPER.readValue(payload,
							new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { }));
				}
				calls.add(new ToolCall(invoked.group(1), args));
				invoked.appendReplacement(cleaned, "");
			}
			if (found) {
				invoked.appendTail(cleaned);
				text = new StringBuilder(cleaned.toString().trim());
			}
			return new Response(text.isEmpty() ? null : text.toString(), calls,
					root.path("stop_reason").asText(null));
		} catch (Exception e) {
			throw new IllegalStateException("cannot parse provider response", e);
		}
	}
}
