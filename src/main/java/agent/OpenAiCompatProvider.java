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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Budget-model chat completions over the OpenAI-compatible wire format. The HTTP call is
 * thin - request shape and response parsing are pure, unit-tested methods, so the adapter
 * is verified offline for its contract and only smoke-run against a live endpoint.
 */
public class OpenAiCompatProvider implements Provider {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final String baseUrl;

	private final String apiKey;

	private final String retry;

	private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

	public OpenAiCompatProvider(String baseUrl, String apiKey, String retry) {
		this.baseUrl = baseUrl;
		this.apiKey = apiKey;
		this.retry = retry;
	}

	@Override
	public Response complete(Request request) {
		// the same bounded policy as the anthropic-messages adapter: transient retries
		// network failures and 5xx three times (1s, 3s backoff); 4xx refuses immediately
		// with the body - a bad key or a bad request will not fix itself by waiting
		boolean transientRetries = !ModelCatalog.RETRY_OFF.equals(retry);
		int attempts = transientRetries ? 3 : 1;
		IllegalStateException last = null;
		for (int attempt = 0; attempt < attempts; attempt++) {
			if (attempt > 0) {
				try {
					Thread.sleep(attempt == 1 ? 1000 : 3000);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					throw last == null
							? new IllegalStateException("provider call interrupted", interrupted) : last;
				}
			}
			try {
				HttpRequest http = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
						.header("Authorization", "Bearer " + apiKey)
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString(buildRequestBody(request)))
						.build();
				HttpResponse<String> response = client.send(http, HttpResponse.BodyHandlers.ofString());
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

	/** The exact wire body: model, grounded message turns, and function-calling tools. */
	public static String buildRequestBody(Request request) {
		try {
			ObjectNode body = MAPPER.createObjectNode();
			body.put("model", request.model());
			ArrayNode messages = body.putArray("messages");
			for (Turn turn : request.turns()) {
				ObjectNode message = messages.addObject();
				message.put("role", turn.role());
				message.put("content", turn.text());
				if (!turn.toolCalls().isEmpty()) {
					ArrayNode calls = message.putArray("tool_calls");
					for (ToolCall call : turn.toolCalls()) {
						ObjectNode callNode = calls.addObject();
						callNode.put("type", "function");
						callNode.putObject("function").put("name", call.name())
								.put("arguments", MAPPER.writeValueAsString(call.args()));
					}
				}
			}
			ArrayNode tools = body.putArray("tools");
			for (Map<String, Object> tool : request.tools()) {
				tools.add(MAPPER.valueToTree(tool));
			}
			return MAPPER.writeValueAsString(body);
		} catch (Exception e) {
			throw new IllegalStateException("cannot serialize request", e);
		}
	}

	/** Extracts the assistant message: content text and/or native tool calls. */
	public static Response parseResponse(String body) {
		try {
			JsonNode root = MAPPER.readTree(body);
			JsonNode message = root.path("choices").path(0).path("message");
			List<ToolCall> calls = new ArrayList<>();
			for (JsonNode call : message.path("tool_calls")) {
				JsonNode function = call.path("function");
				Map<String, Object> args = new LinkedHashMap<>();
				JsonNode arguments = function.path("arguments");
				if (arguments.isTextual() && !arguments.asText().isBlank()) {
					for (Map.Entry<String, JsonNode> e : MAPPER.readTree(arguments.asText()).properties()) {
						args.put(e.getKey(), MAPPER.convertValue(e.getValue(), Object.class));
					}
				} else if (arguments.isObject()) {
					args.putAll(MAPPER.convertValue(arguments, Map.class));
				}
				calls.add(new ToolCall(function.path("name").asText(), args));
			}
			String text = message.path("content").isMissingNode() ? null : message.path("content").asText(null);
			return new Response(text, calls,
					root.path("choices").path(0).path("finish_reason").asText(null));
		} catch (Exception e) {
			throw new IllegalStateException("cannot parse provider response", e);
		}
	}
}
