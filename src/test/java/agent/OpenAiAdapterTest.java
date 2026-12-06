package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The openai-compat adapter: the wire body carries the model, the grounded turns and the
 * tools; the response's content and tool_calls parse into the same Response the loop
 * executes; and the retry policy matches the anthropic-messages adapter - transient
 * retries network failures and 5xx three times (1s, 3s), off fails on the first error,
 * 4xx refuses immediately with the body.
 */
class OpenAiAdapterTest {

	private static final String TEXT_REPLY =
			"{\"choices\":[{\"message\":{\"role\":\"assistant\","
					+ "\"content\":\"the stub model's answer\"}}]}";

	private static final String TOOL_REPLY =
			"{\"choices\":[{\"finish_reason\":\"tool_calls\","
					+ "\"message\":{\"role\":\"assistant\",\"content\":\"staging the rename\","
					+ "\"tool_calls\":[{\"id\":\"call_1\",\"type\":\"function\","
					+ "\"function\":{\"name\":\"propose_flow\","
					+ "\"arguments\":\"{\\\"op\\\":\\\"set-param\\\",\\\"value\\\":40}\"}}]}}]}";

	@Test
	void theWireBodyCarriesModelTurnsAndTools() {
		Provider.Request request = new Provider.Request("stub-model",
				List.of(Provider.Turn.of("system", "grounding text"),
						Provider.Turn.of("user", "rename the thesis flow"),
						Provider.Turn.of("tool", "propose_flow -> staged for confirm")),
				List.of(Map.of("type", "function", "function",
						Map.of("name", "propose_flow", "description", "stage a flow change",
								"parameters", Map.of("type", "object", "properties", Map.of())))));
		String body = OpenAiCompatProvider.buildRequestBody(request);

		assertTrue(body.contains("\"model\":\"stub-model\""), "the model travels");
		assertTrue(body.contains("grounding text") && body.contains("rename the thesis flow"),
				"the grounded turns travel as messages: " + body);
		assertTrue(body.contains("\"tools\":"), "the tools travel as the tools array");
	}

	@Test
	void theResponseParsesContentAndToolCalls() {
		Provider.Response response = OpenAiCompatProvider.parseResponse(TOOL_REPLY);
		assertEquals("staging the rename", response.text());
		assertEquals(1, response.toolCalls().size(), "the tool_call became a call");
		assertEquals("propose_flow", response.toolCalls().get(0).name());
		assertEquals(40, response.toolCalls().get(0).args().get("value"));
		assertEquals("tool_calls", response.stopReason(), "the finish reason travels for the probe");
	}

	@Test
	void aStubbedOpenAiEndpointRoundTripsTheGroundedTurn() throws Exception {
		AtomicInteger requests = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/chat/completions", exchange -> {
			requests.incrementAndGet();
			assertTrue(new String(exchange.getRequestBody().readAllBytes(),
					StandardCharsets.UTF_8).contains("stub-model"), "the model travels on the wire");
			byte[] body = TEXT_REPLY.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		try {
			OpenAiCompatProvider provider = new OpenAiCompatProvider(
					"http://127.0.0.1:" + server.getAddress().getPort(), "key-abc",
					ModelCatalog.RETRY_TRANSIENT);
			Provider.Response response = provider.complete(new Provider.Request(
					"stub-model",
					List.of(Provider.Turn.of("system", "grounding text"),
							Provider.Turn.of("user", "hello")),
					List.of()));
			assertEquals("the stub model's answer", response.text(),
					"the adapter carries the model's own answer");
			assertEquals(1, requests.get(), "a clean answer makes exactly one request");
		} finally {
			server.stop(0);
		}
	}

	@Test
	void transientFailuresRetryBoundedThenSucceed() throws Exception {
		AtomicInteger requests = new AtomicInteger();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/chat/completions", exchange -> {
			int n = requests.incrementAndGet();
			if (n == 1) {
				exchange.sendResponseHeaders(500, 0);
				exchange.close();
				return;
			}
			byte[] body = TEXT_REPLY.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		try {
			OpenAiCompatProvider provider = new OpenAiCompatProvider(
					"http://127.0.0.1:" + server.getAddress().getPort(), "k",
					ModelCatalog.RETRY_TRANSIENT);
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
		server.createContext("/chat/completions", exchange -> {
			requests.incrementAndGet();
			exchange.sendResponseHeaders(500, 0);
			exchange.close();
		});
		server.start();
		try {
			OpenAiCompatProvider provider = new OpenAiCompatProvider(
					"http://127.0.0.1:" + server.getAddress().getPort(), "k",
					ModelCatalog.RETRY_OFF);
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
		server.createContext("/chat/completions", exchange -> {
			requests.incrementAndGet();
			byte[] body = "{\"error\":{\"message\":\"bad key\"}}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(401, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		try {
			OpenAiCompatProvider provider = new OpenAiCompatProvider(
					"http://127.0.0.1:" + server.getAddress().getPort(), "wrong-key",
					ModelCatalog.RETRY_TRANSIENT);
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
}
