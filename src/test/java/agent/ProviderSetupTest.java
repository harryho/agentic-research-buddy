package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The model setup as the studio uses it: the saved configuration is read at startup, a new
 * setup swaps the live provider in place, and the banner says which state the connection
 * is actually in.
 */
class ProviderSetupTest {

	@TempDir
	Path workDir;

	private static ProviderConfig.Setup setup(String baseUrl, String model) {
		return new ProviderConfig.Setup("openai-compat", baseUrl, model, "key-abc");
	}

	@Test
	void withNothingConfiguredTheStudioIsInTheDemoStateAndTheChatStillWorks() {
		ProviderSession session = new ProviderSession(workDir);

		assertEquals(ProviderSession.State.DEMO, session.state(), "nothing configured = the demo state");
		assertTrue(session.available(), "the demo provider answers, so the chat is usable");
		assertEquals("budget-model", session.model(), "the demo model name");
		assertTrue(session.bannerLine().contains("demo"),
				"the banner says so honestly: " + session.bannerLine());
	}

	@Test
	void aSavedSetupIsReadAtStartup() throws Exception {
		ProviderConfig.save(ProviderConfig.defaultPath(workDir), setup("http://localhost:9/v1", "my-model"));

		ProviderSession session = new ProviderSession(workDir);

		assertEquals("my-model", session.model(), "the configured model is the one the chat uses");
		assertTrue(session.setup() != null && session.setup().apiKey().equals("key-abc"),
				"the key comes from the local config file");
		assertEquals(ProviderSession.State.OFFLINE, session.state(),
				"until the probe answers, the state is not claimed to be connected");
	}

	@Test
	void savingASetupWritesItLocallyAndSwapsTheProviderInPlace() throws Exception {
		ProviderSession session = new ProviderSession(workDir);
		Object before = session.provider();

		session.apply(setup("http://localhost:9/v1", "my-model"));

		assertTrue(Files.exists(ModelCatalog.defaultPath(workDir)),
				"the setup is written to the provider catalog (models.json)");
		assertNotSame(before, session.provider(), "the provider was swapped, not reused");
		assertEquals("my-model", session.model(), "the new model name is in effect");
		assertTrue(session.setup().apiKey().equals("key-abc"), "the key stays in the local setup");
	}

	@Test
	void theLoopTalksToTheSwappedProviderFromItsNextTurn() {
		ToolRegistry tools = new ToolRegistry();
		List<Provider.Turn> asked = new java.util.ArrayList<>();
		Provider first = request -> {
			asked.add(request.turns().get(0));
			return Provider.Response.text("the first provider");
		};
		Provider second = request -> {
			asked.add(request.turns().get(0));
			return Provider.Response.text("the second provider");
		};
		AgentLoop loop = new AgentLoop(first, tools, "m", List::of, 4000);

		assertEquals("the first provider", loop.run("hello").message(), "the loop starts on its provider");

		loop.setProvider(second);
		assertEquals("the second provider", loop.run("hello again").message(),
				"after the swap the next turn already uses the new provider");
		assertEquals(2, asked.size(), "both providers were asked, in turn");
	}

	@Test
	void theBannerNeverClaimsAConnectionItDoesNotHave() {
		ProviderSession session = new ProviderSession(workDir);
		session.apply(setup("http://localhost:9/v1", "my-model"));

		assertEquals(ProviderSession.State.CHECKING, session.state(),
				"the state is checking until the probe answers");
		assertTrue(session.bannerLine().contains("checking"),
				"the banner says it is checking: " + session.bannerLine());

		session.probeNow();
		assertEquals(ProviderSession.State.OFFLINE, session.state(),
				"an unreachable provider settles offline");
		assertFalse(session.available(), "an offline provider means the chat input is disabled");
		assertTrue(session.bannerLine().contains("offline"),
				"the banner says so honestly: " + session.bannerLine());
	}
}
