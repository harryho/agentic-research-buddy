package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The provider wiring end to end against a stub OpenAI-compatible endpoint: the studio
 * reads the saved setup, the probe reaches the endpoint, and the chat's next turn carries
 * the model's own answer - the honest proof that the setup is more than a menu item.
 */
class ProviderSessionLiveTest {

	@TempDir
	Path workDir;

	/** A stub endpoint that speaks the chat-completions shape and captures what arrives. */
	private record Stub(HttpServer server, String baseUrl, AtomicInteger calls,
			List<byte[]> bodies) {
	}

	private Stub startStub() throws Exception {
		AtomicInteger calls = new AtomicInteger();
		List<byte[]> bodies = java.util.Collections.synchronizedList(new ArrayList<>());
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/chat/completions", exchange -> {
			calls.incrementAndGet();
			bodies.add(exchange.getRequestBody().readAllBytes());
			byte[] body = ("{\"choices\":[{\"message\":{\"role\":\"assistant\","
					+ "\"content\":\"the stub model's answer\"}}]}").getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(body);
			}
		});
		server.start();
		String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
		return new Stub(server, baseUrl, calls, bodies);
	}

	@Test
	void aConfiguredStudioProbesTheEndpointAndTheChatCarriesTheModelsAnswer() throws Exception {
		Stub stub = startStub();
		try {
			ProviderConfig.save(ProviderConfig.defaultPath(workDir),
					new ProviderConfig.Setup("openai-compat", stub.baseUrl(), "stub-model", "key-abc"));

			ProviderSession session = new ProviderSession(workDir);
			assertEquals(ProviderSession.State.OFFLINE, session.state(),
					"before the probe the connection is not claimed");
			assertEquals("stub-model", session.model(), "the configured model is in effect");

			assertEquals(ProviderSession.State.CONNECTED, session.probeNow(),
					"the probe reaches the configured endpoint");
			assertTrue(session.available(), "a connected provider means the chat is usable");
			assertTrue(session.bannerLine().contains("connected"),
					"the banner says connected: " + session.bannerLine());
			assertTrue(stub.calls().get() >= 1, "the probe really called the endpoint");

			// the chat's next turn carries the model's own answer
			ToolRegistry tools = new ToolRegistry();
			List<String> bodies = new ArrayList<>();
			AgentLoop loop = new AgentLoop(session.provider(), tools, session.model(),
					List::of, 4000);
			AgentLoop.Outcome outcome = loop.run("hello");
			assertEquals("the stub model's answer", outcome.message(),
					"the chat talks to the configured model");
			assertTrue(stub.calls().get() >= 2, "the turn really called the endpoint");
		} finally {
			stub.server().stop(0);
		}
	}

	@Test
	void anUnreachableEndpointSettlesOfflineWithoutBreakingTheStudio() throws Exception {
		// a port nothing listens on
		int freePort;
		try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
			freePort = socket.getLocalPort();
		}
		ProviderConfig.save(ProviderConfig.defaultPath(workDir), new ProviderConfig.Setup(
				"openai-compat", "http://127.0.0.1:" + freePort + "/v1", "stub-model", "key-abc"));

		ProviderSession session = new ProviderSession(workDir);
		assertEquals(ProviderSession.State.OFFLINE, session.probeNow(),
				"an unreachable endpoint settles offline");
		assertEquals(false, session.available(), "the chat input is disabled while offline");
		assertTrue(session.bannerLine().contains("offline"),
				"the banner says so honestly: " + session.bannerLine());
	}

	@Test
	void theSameTurnSendsTheSameBytesWhicheverSetupTheSettingsPathInstalls() throws Exception {
		Stub first = startStub();
		Stub second = startStub();
		try {
			ProviderSession session = new ProviderSession(workDir);
			session.apply(new ProviderConfig.Setup("openai-compat", first.baseUrl(),
					"stub-model", "key-abc"));
			AgentLoop loop = new AgentLoop(session.provider(), new ToolRegistry(), session.model(),
					List::of, 4000);
			loop.run("hello");
			byte[] viaFirst = first.bodies().get(first.bodies().size() - 1);

			session.apply(new ProviderConfig.Setup("openai-compat", second.baseUrl(),
					"stub-model", "key-abc"));
			AgentLoop swapped = new AgentLoop(session.provider(), new ToolRegistry(),
					session.model(), List::of, 4000);
			swapped.run("hello");
			byte[] viaSecond = second.bodies().get(second.bodies().size() - 1);

			org.junit.jupiter.api.Assertions.assertArrayEquals(viaFirst, viaSecond,
					"the settings path swaps the endpoint, never the request bytes");
		} finally {
			first.server().stop(0);
			second.server().stop(0);
		}
	}
}
