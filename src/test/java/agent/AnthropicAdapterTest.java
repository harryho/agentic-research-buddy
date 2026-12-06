package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The anthropic-messages adapter: the wire body carries the system turn, the grounded
 * turns and the input_schema tools; the response's text and tool_use blocks parse into
 * the same Response the loop executes; the retry policy is bounded; and the live z.ai
 * leg runs only when ZAI_API_KEY is in the environment (the key never enters the repo).
 */
class AnthropicAdapterTest {

	private static final String TEXT_REPLY =
			"{\"content\":[{\"type\":\"text\",\"text\":\"the stub model's answer\"}],"
					+ "\"stop_reason\":\"end_turn\",\"role\":\"assistant\"}";

	private static final String TOOL_REPLY =
			"{\"content\":[{\"type\":\"text\",\"text\":\"staging the rename\"},"
					+ "{\"type\":\"tool_use\",\"id\":\"call_proposeflow_1\",\"name\":\"propose_flow\","
					+ "\"input\":{\"op\":\"set-param\",\"value\":40}}],"
					+ "\"stop_reason\":\"tool_use\",\"role\":\"assistant\"}";

	@Test
	void theWireBodyCarriesSystemToolsTurnsAndMaxTokens() {
		Provider.Request request = new Provider.Request("stub-model",
				List.of(Provider.Turn.of("system", "grounding text"),
						Provider.Turn.of("user", "rename the thesis flow"),
						Provider.Turn.of("tool", "propose_flow -> staged for confirm")),
				List.of(Map.of("name", "propose_flow", "description", "stage a flow change",
						"parameters", Map.of("type", "object", "properties", Map.of()))));
		String body = AnthropicMessagesProvider.buildRequestBody(request, 8192);

		assertTrue(body.contains("\"model\":\"stub-model\""), "the model travels");
		assertTrue(body.contains("\"max_tokens\":8192"), "the output budget travels");
		assertTrue(body.contains("\"system\":\"grounding text\""),
				"the system turns join the system field: " + body);
		assertTrue(body.contains("input_schema") && body.contains("propose_flow"),
				"the tools travel as input_schema definitions");
		assertTrue(body.contains("[tool result] propose_flow"),
				"a tool-result turn travels as user text");
		assertTrue(body.contains("\"role\":\"user\""), "the turns travel as messages");
	}

	@Test
	void theResponseParsesTextAndToolUseBlocks() {
		Provider.Response response = AnthropicMessagesProvider.parseResponse(TOOL_REPLY);
		assertEquals("staging the rename", response.text());
		assertEquals(1, response.toolCalls().size(), "the tool_use block became a call");
		assertEquals("propose_flow", response.toolCalls().get(0).name());
		assertEquals(40, response.toolCalls().get(0).args().get("value"));
		assertEquals("tool_use", response.stopReason(), "the stop reason travels for the probe");
	}

	@Test
	void aStubbedAnthropicEndpointRoundTripsTheGroundedTurn() throws Exception {
		Stub stub = new Stub(java.util.List.of(TEXT_REPLY));
		try {
			AnthropicMessagesProvider provider = new AnthropicMessagesProvider(stub.baseUrl(),
					"key-abc", ModelCatalog.RETRY_TRANSIENT, 8192);
			Provider.Response response = provider.complete(new Provider.Request(
					"stub-model",
					List.of(Provider.Turn.of("system", "grounding text"),
							Provider.Turn.of("user", "hello")),
					List.of()));
			assertEquals("the stub model's answer", response.text(),
					"the adapter carries the model's own answer");
			assertTrue(stub.lastBody().contains("grounding text"), "the grounding travels");
			assertTrue(stub.lastBody().contains("stub-model"), "the model travels");
		} finally {
			stub.server().stop(0);
		}
	}

	@Test
	void transientFailuresRetryBoundedThenSucceed() throws Exception {
		AtomicInteger requests = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/messages", exchange -> {
			int n = requests.incrementAndGet();
			byte[] body;
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			if (n == 1) {
				exchange.sendResponseHeaders(500, 0);
				exchange.close();
				return;
			}
			body = TEXT_REPLY.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		try {
			AnthropicMessagesProvider provider = new AnthropicMessagesProvider(
					"http://127.0.0.1:" + server.getAddress().getPort(), "k",
					ModelCatalog.RETRY_TRANSIENT, 8192);
			Provider.Response response = provider.complete(new Provider.Request("m",
					List.of(Provider.Turn.of("user", "ping")), List.of()));
			assertEquals("the stub model's answer", response.text(),
					"a transient 500 is retried and the retry succeeds");
			assertEquals(2, requests.get(), "exactly one retry");
		} finally {
			server.stop(0);
		}
	}

	@Test
	void retryOffFailsOnTheFirstError() throws Exception {
		AtomicInteger requests = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/messages", exchange -> {
			requests.incrementAndGet();
			exchange.sendResponseHeaders(500, 0);
			exchange.close();
		});
		server.start();
		try {
			AnthropicMessagesProvider provider = new AnthropicMessagesProvider(
					"http://127.0.0.1:" + server.getAddress().getPort(), "k",
					ModelCatalog.RETRY_OFF, 8192);
			try {
				provider.complete(new Provider.Request("m",
						List.of(Provider.Turn.of("user", "ping")), List.of()));
				fail("retry off must surface the first failure");
			} catch (IllegalStateException expected) {
				assertTrue(expected.getMessage().contains("provider"), expected.getMessage());
			}
			assertEquals(1, requests.get(), "retry off made exactly one request");
		} finally {
			server.stop(0);
		}
	}

	@Test
	void a4xxRefusesImmediatelyWithoutRetry() throws Exception {
		AtomicInteger requests = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/messages", exchange -> {
			requests.incrementAndGet();
			byte[] body = "{\"error\":{\"message\":\"bad key\"}}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(401, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		try {
			AnthropicMessagesProvider provider = new AnthropicMessagesProvider(
					"http://127.0.0.1:" + server.getAddress().getPort(), "wrong-key",
					ModelCatalog.RETRY_TRANSIENT, 8192);
			try {
				provider.complete(new Provider.Request("m",
						List.of(Provider.Turn.of("user", "ping")), List.of()));
				fail("a 4xx is a refusal, not a transient");
			} catch (IllegalStateException expected) {
				assertTrue(expected.getMessage().contains("provider refused (401)")
						&& expected.getMessage().contains("bad key"),
						"the refusal carries the status and the body: " + expected.getMessage());
			}
			assertEquals(1, requests.get(), "a 4xx is never retried");
		} finally {
			server.stop(0);
		}
	}

	@Test
	void theLiveZaiEndpointAnswersThroughTheAdapter() throws Exception {
		String key = System.getenv("ZAI_API_KEY");
		org.junit.jupiter.api.Assumptions.assumeTrue(key != null && !key.isBlank(),
				"the live z.ai leg runs only when ZAI_API_KEY is in the environment");
		AnthropicMessagesProvider provider = new AnthropicMessagesProvider(
				"https://api.z.ai/api/anthropic", key, ModelCatalog.RETRY_TRANSIENT, 8192);
		Provider.Response response = provider.complete(new Provider.Request(
				"glm-5.3-flash",
				List.of(Provider.Turn.of("user",
						"Reply with exactly this word and nothing else: studio-live-ok")),
				List.of()));
		assertTrue(response.text() != null && !response.text().isBlank(),
				"the live model answered through the anthropic-messages adapter");
	}

	/** A stub anthropic endpoint answering a fixed body sequence, remembering requests. */
	private static final class Stub {

		private final HttpServer server;

		private final String baseUrl;

		private final List<String> bodies;

		private final List<String> seen =
				new java.util.concurrent.CopyOnWriteArrayList<>();

		Stub(List<String> bodies) throws Exception {
			this.bodies = bodies;
			HttpServer created = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			created.createContext("/v1/messages", exchange -> {
				seen.add(new String(exchange.getRequestBody().readAllBytes(),
						StandardCharsets.UTF_8));
				String body = bodies.get(Math.min(seen.size() - 1, bodies.size() - 1));
				byte[] payload = body.getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, payload.length);
				exchange.getResponseBody().write(payload);
				exchange.close();
			});
			created.start();
			this.server = created;
			this.baseUrl = "http://127.0.0.1:" + created.getAddress().getPort();
		}

		String lastBody() {
			return seen.isEmpty() ? "" : seen.get(seen.size() - 1);
		}

		HttpServer server() {
			return server;
		}

		String baseUrl() {
			return baseUrl;
		}
	}
}
