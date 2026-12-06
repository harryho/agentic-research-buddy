package agent;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The "test connection" probe: a parseable completion of any shape proves the endpoint,
 * the key and the model — including a reasoning model that spent its whole budget
 * thinking and answered with no text (that false negative said "the model answered
 * nothing" while the chat, on the full budget, worked fine).
 */
class ProviderProbeTest {

	/** A reasoning model's reply: thinking only, budget exhausted, no text block. */
	private static final String THINKING_ONLY = "{\"content\":[{\"type\":\"thinking\","
			+ "\"thinking\":\"the model reasoned here\"}],\"stop_reason\":\"max_tokens\","
			+ "\"role\":\"assistant\"}";

	@Test
	void aReasoningModelThatAnswersThinkingOnlyStillProvesTheConnection() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/messages", exchange -> {
			byte[] body = THINKING_ONLY.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		try {
			ProviderConfig.Setup setup = new ProviderConfig.Setup("anthropic-messages",
					"http://127.0.0.1:" + server.getAddress().getPort(), "glm-5.3-flash", "k");
			assertTrue(ProviderConfig.probe(setup, 10_000),
					"a thinking-only, max_tokens-stopped answer IS a connection");
		} finally {
			server.stop(0);
		}
	}

	@Test
	void aRefusingEndpointDoesNotProbeGreen() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/messages", exchange -> {
			byte[] body = "{\"error\":{\"message\":\"bad key\"}}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(401, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		try {
			ProviderConfig.Setup setup = new ProviderConfig.Setup("anthropic-messages",
					"http://127.0.0.1:" + server.getAddress().getPort(), "glm-5.3-flash", "wrong");
			assertFalse(ProviderConfig.probe(setup, 10_000),
					"a 401 is not a connection");
		} finally {
			server.stop(0);
		}
	}

	@Test
	void anUnreachableEndpointDoesNotProbeGreen() throws Exception {
		// a closed port: the connection fails inside the patience window
		ProviderConfig.Setup setup = new ProviderConfig.Setup("anthropic-messages",
				"http://127.0.0.1:1/v1/messages", "glm-5.3-flash", "k");
		assertFalse(ProviderConfig.probe(setup, 5_000), "nothing listens there");
	}

	@Test
	void theDialogProbePathConnectsToZaiWhenTheKeyIsPresent() throws Exception {
		// the exact seam the model-setup dialog's "test connection" uses, against the
		// human's real provider - the false negative that shipped 2026-12-06 said
		// "the model answered nothing" here while the chat worked on the same key
		String key = System.getenv("ZAI_API_KEY");
		org.junit.jupiter.api.Assumptions.assumeTrue(key != null && !key.isBlank(),
				"the live probe leg runs only when ZAI_API_KEY is in the environment");
		ProviderConfig.Setup setup = new ProviderConfig.Setup("anthropic-messages",
				"https://api.z.ai/api/anthropic", "glm-5.3-flash", key);
		assertTrue(ProviderConfig.probe(setup, 30_000),
				"the live probe proves the z.ai connection through the dialog seam");
	}

	@Test
	void theOpenRouterRowProbesGreenWithARealKey() throws Exception {
		// the shipped openrouter row (anthropic-messages, x-api-key) against the real
		// endpoint - proven live 2026-12-06 (HTTP 200 with a model answer)
		String key = System.getenv("OPENROUTER_API_KEY");
		org.junit.jupiter.api.Assumptions.assumeTrue(key != null && !key.isBlank(),
				"the live openrouter leg runs only when OPENROUTER_API_KEY is in the environment");
		ProviderConfig.Setup setup = new ProviderConfig.Setup("anthropic-messages",
				"https://openrouter.ai/api", "anthropic/claude-sonnet-5.5", key);
		assertTrue(ProviderConfig.probe(setup, 30_000),
				"the openrouter row proves the connection through the dialog seam");
	}

	@Test
	void theOpenAiCompatibleShapeAnswersLiveThroughOpenRouter() throws Exception {
		// opencode and kilo speak the chat/completions shape - this proves that shape
		// end-to-end against a real endpoint (the same shape they use)
		String key = System.getenv("OPENROUTER_API_KEY");
		org.junit.jupiter.api.Assumptions.assumeTrue(key != null && !key.isBlank(),
				"the live openai-compat leg runs only when OPENROUTER_API_KEY is in the environment");
		OpenAiCompatProvider provider = new OpenAiCompatProvider(
				"https://openrouter.ai/api/v1", key, ModelCatalog.RETRY_TRANSIENT);
		Provider.Response response = provider.complete(new Provider.Request(
				"z-ai/glm-5.3-flash",
				List.of(Provider.Turn.of("user", "Reply with exactly: studio-live-ok")), List.of()));
		assertTrue(response.connected(),
				"the chat/completions shape the opencode and kilo rows use answers live: "
						+ response.text());
	}
}
