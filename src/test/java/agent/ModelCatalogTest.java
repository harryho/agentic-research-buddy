package agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The provider catalog: a pre-catalog setup migrates into a one-provider catalog with the
 * key intact; the shipped presets start keys-empty with demo active; edits round-trip;
 * and an api the studio cannot speak yet answers offline honestly instead of pretending.
 */
class ModelCatalogTest {

	@TempDir
	Path workDir;

	private Path legacySetup(String provider, String baseUrl, String model, String key)
			throws Exception {
		Path legacy = ModelCatalog.legacyPath(workDir);
		Files.createDirectories(legacy.getParent());
		Files.writeString(legacy, "{ \"provider\": \"" + provider + "\", \"baseUrl\": \""
				+ baseUrl + "\", \"model\": \"" + model + "\", \"apiKey\": \"" + key + "\" }");
		return legacy;
	}

	@Test
	void aPreCatalogSetupMigratesIntoAOneProviderCatalogWithTheKeyIntact() throws Exception {
		Path legacy = legacySetup("openai-compat", "http://localhost:1234/v1",
				"my-local-model", "sk-secret-123");
		Path catalogPath = ModelCatalog.defaultPath(workDir);

		ModelCatalog.Catalog catalog = ModelCatalog.load(catalogPath, legacy);

		assertEquals(1, catalog.providers().size(), "one provider carried over");
		ModelCatalog.Provider carried = catalog.providers().get(0);
		assertEquals("openai-compat", carried.id());
		assertEquals("http://localhost:1234/v1", carried.baseUrl());
		assertEquals("sk-secret-123", carried.apiKey(), "the saved key survives the migration");
		assertEquals("transient", carried.retry(), "the retry policy defaults to bounded");
		assertTrue(carried.models().stream().anyMatch(m -> m.id().equals("my-local-model")),
				"the legacy model joins the provider's model catalog");
		assertEquals("openai-compat", catalog.active().provider());
		assertEquals("my-local-model", catalog.active().model());
		assertTrue(Files.exists(catalogPath), "the catalog is written back in its own shape");
		String onDisk = Files.readString(catalogPath);
		assertTrue(onDisk.contains("providers"), "the file is the catalog shape");
		assertTrue(onDisk.contains("sk-secret-123"), "the key stays in the local-only file");
	}

	@Test
	void noSetupAtAllStartsFromTheShippedPresetsWithDemoActive() throws Exception {
		ModelCatalog.Catalog catalog = ModelCatalog.load(ModelCatalog.defaultPath(workDir),
				ModelCatalog.legacyPath(workDir));

		assertTrue(catalog.providers().size() >= 8,
				"the known providers ship as presets: " + catalog.providers().size());
		assertTrue(catalog.providers().stream().anyMatch(p -> p.id().equals("zai-anthropic")),
				"the human's own provider set is among the presets");
		assertTrue(catalog.providers().stream().allMatch(p -> p.apiKey().isEmpty()),
				"presets carry empty keys");
		assertTrue(catalog.providers().stream()
				.anyMatch(p -> p.api().equals(ModelCatalog.API_ANTHROPIC_MESSAGES)),
				"the anthropic-messages shape is a first-class api");
		// first-party paid APIs (the human's ask): claude on the anthropic-messages shape
		// with the bare anthropic base (the adapter appends /v1/messages), openai on the
		// chat-completions shape with the /v1 base
		ModelCatalog.Provider claude = catalog.providers().stream()
				.filter(p -> p.id().equals("claude")).findFirst().orElseThrow();
		assertEquals("https://api.anthropic.com", claude.baseUrl(),
				"bare anthropic base - the adapter appends /v1/messages");
		assertEquals(ModelCatalog.API_ANTHROPIC_MESSAGES, claude.api());
		assertTrue(claude.models().stream().anyMatch(m -> m.id().equals("claude-fable-5-2")),
				"the current claude lineup ships: " + claude.models());
		ModelCatalog.Provider openai = catalog.providers().stream()
				.filter(p -> p.id().equals("openai")).findFirst().orElseThrow();
		assertEquals("https://api.openai.com/v1", openai.baseUrl(),
				"the /v1 base - the adapter appends /chat/completions");
		assertEquals(ModelCatalog.API_OPENAI_COMPAT, openai.api());
		assertTrue(openai.models().stream().anyMatch(m -> m.id().equals("gpt-6.2-astra")),
				"the current openai lineup ships: " + openai.models());
		// openrouter keeps the anthropic-messages shape (proven live against
		// openrouter.ai/api/v1/messages with x-api-key) and carries the full model
		// list the endpoint accepts - claude, gpt, glm, kimi, deepseek
		ModelCatalog.Provider openrouter = catalog.providers().stream()
				.filter(p -> p.id().equals("openrouter")).findFirst().orElseThrow();
		assertEquals("https://openrouter.ai/api", openrouter.baseUrl(),
				"bare openrouter base - the adapter appends /v1/messages");
		assertEquals(ModelCatalog.API_ANTHROPIC_MESSAGES, openrouter.api());
		assertTrue(openrouter.models().stream().anyMatch(m -> m.id().equals("anthropic/claude-sonnet-5.5")),
				"openrouter ships the canonical model ids: " + openrouter.models());
		// opencode zen: chat/completions (the one protocol the studio speaks there),
		// base carries /v1 because the adapter appends /chat/completions
		ModelCatalog.Provider opencode = catalog.providers().stream()
				.filter(p -> p.id().equals("opencode")).findFirst().orElseThrow();
		assertEquals("https://opencode.ai/zen/v1", opencode.baseUrl(),
				"the zen base - the adapter appends /chat/completions");
		assertEquals(ModelCatalog.API_OPENAI_COMPAT, opencode.api());
		assertTrue(opencode.models().stream().anyMatch(m -> m.id().equals("glm-5.3-flash")),
				"zen ships the models on its chat/completions endpoint: " + opencode.models());
		// kilo gateway: OpenAI-compatible, Bearer key, no /v1 in the base
		ModelCatalog.Provider kilo = catalog.providers().stream()
				.filter(p -> p.id().equals("kilo")).findFirst().orElseThrow();
		assertEquals("https://api.kilo.ai/api/gateway", kilo.baseUrl(),
				"the gateway base - the adapter appends /chat/completions");
		assertEquals(ModelCatalog.API_OPENAI_COMPAT, kilo.api());
		assertTrue(kilo.models().stream().anyMatch(m -> m.id().equals("z-ai/glm-5.3-flash")),
				"kilo ships gateway model ids: " + kilo.models());
		assertEquals("demo", catalog.active().provider(), "demo is active until configured");
	}

	@Test
	void newShippedProvidersFoldIntoAnExistingSavedCatalog() throws Exception {
		// the human's ask: a user who saved their models.json before claude/openai
		// shipped still gets them — the saved record (keys, edits, active) is preserved
		ModelCatalog.Catalog saved = new ModelCatalog.Catalog(
				List.of(new ModelCatalog.Provider("zai-anthropic", "Z.ai (Zhipu)",
						ModelCatalog.API_ANTHROPIC_MESSAGES, "https://api.z.ai/api/anthropic",
						"sk-zai-key", ModelCatalog.RETRY_TRANSIENT,
						List.of(new ModelCatalog.ModelSpec("glm-5.3-flash", "GLM-5.3-Flash",
								1_000_000, 128_000, List.of("text"))))),
				new ModelCatalog.Active("zai-anthropic", "glm-5.3-flash"));
		ModelCatalog.save(ModelCatalog.defaultPath(workDir), saved);

		ModelCatalog.Catalog reloaded = ModelCatalog.load(ModelCatalog.defaultPath(workDir),
				ModelCatalog.legacyPath(workDir));

		assertTrue(reloaded.providers().stream().anyMatch(p -> p.id().equals("claude")
				&& p.apiKey().isEmpty()), "claude folds in with an empty key");
		assertTrue(reloaded.providers().stream().anyMatch(p -> p.id().equals("openai")
				&& p.models().stream().anyMatch(m -> m.id().equals("gpt-6.2-astra"))),
				"openai folds in with its shipped models");
		assertEquals("sk-zai-key", reloaded.providers().stream()
				.filter(p -> p.id().equals("zai-anthropic")).findFirst().orElseThrow().apiKey(),
				"the saved key survives the fold");
		assertEquals("zai-anthropic", reloaded.active().provider(), "the saved active stays");
	}

	@Test
	void editsRoundTripThroughTheFile() throws Exception {
		Path catalogPath = ModelCatalog.defaultPath(workDir);
		ModelCatalog.Catalog catalog = ModelCatalog.load(catalogPath,
				ModelCatalog.legacyPath(workDir));
		catalog = ModelCatalog.applySetup(catalog, new ProviderConfig.Setup(
				"zai-anthropic", "https://api.z.ai/api/anthropic", "glm-5.3-flash",
				"zai-key-abc"));
		ModelCatalog.save(catalogPath, catalog);

		ModelCatalog.Catalog reloaded = ModelCatalog.load(catalogPath,
				ModelCatalog.legacyPath(workDir));
		assertEquals("zai-anthropic", reloaded.active().provider());
		assertEquals("glm-5.3-flash", reloaded.active().model());
		ModelCatalog.Provider zai = reloaded.providers().stream()
				.filter(p -> p.id().equals("zai-anthropic")).findFirst().orElseThrow();
		assertEquals("zai-key-abc", zai.apiKey(), "the key round-trips");
		assertTrue(zai.models().stream().anyMatch(m -> m.id().equals("glm-5.3-flash")),
				"the active model sits in the provider's catalog");
		var activeSetup = ModelCatalog.activeSetup(reloaded);
		assertTrue(activeSetup.isPresent());
		assertEquals("anthropic-messages", activeSetup.get().provider(),
				"the setup view names the api shape the adapter must speak");
		assertEquals("zai-key-abc", activeSetup.get().apiKey());
	}

	@Test
	void aWrongKeyAnswersOfflineHonestly() throws Exception {
		ModelCatalog.Catalog catalog = ModelCatalog.load(ModelCatalog.defaultPath(workDir),
				ModelCatalog.legacyPath(workDir));
		catalog = ModelCatalog.applySetup(catalog, new ProviderConfig.Setup(
				"zai-anthropic", "https://api.z.ai/api/anthropic", "glm-5.3-flash", "wrong-key"));
		var setup = ModelCatalog.activeSetup(catalog).orElseThrow();

		assertTrue(ProviderConfig.probe(setup) == false,
				"a wrong key probes offline - never connected-by-pretence");
		Provider provider = ProviderConfig.provider(setup);
		try {
			provider.complete(new Provider.Request("glm-5.3-flash",
					List.of(Provider.Turn.of("user", "ping")), List.of()));
			org.junit.jupiter.api.Assertions.fail("a wrong key must refuse the call");
		} catch (IllegalStateException expected) {
			assertTrue(expected.getMessage().contains("401") || expected.getMessage().contains("refused"),
					"the refusal carries the real failure: " + expected.getMessage());
		}
	}

	@Test
	void theSessionMigratesAndAppliesThroughTheCatalog() throws Exception {
		legacySetup("openai-compat", "http://localhost:1234/v1", "my-local-model", "sk-live-9");
		ProviderSession session = new ProviderSession(workDir);
		assertEquals("my-local-model", session.model(),
				"the migrated catalog holds the active model");
		assertTrue(session.catalog().providers().get(0).apiKey().equals("sk-live-9"));

		session.apply(new ProviderConfig.Setup("openai-compat", "http://127.0.0.1:9/v1",
				"other-model", "sk-live-9"));
		ModelCatalog.Catalog onDisk = ModelCatalog.load(ModelCatalog.defaultPath(workDir),
				ModelCatalog.legacyPath(workDir));
		assertEquals("other-model", onDisk.active().model(), "the apply lands in the catalog");
		assertTrue(onDisk.providers().stream().anyMatch(p -> p.baseUrl().equals("http://127.0.0.1:9/v1")),
				"the edited provider entry updated in place");
		assertTrue(Files.readString(ModelCatalog.defaultPath(workDir)).contains("models"),
				"the session persists the catalog shape, not the legacy shape");
	}

	@Test
	void theGroundingBudgetDerivesFromTheActiveModelClamped() {
		var defaults = ModelCatalog.defaults();
		assertEquals(4000, ModelCatalog.budgetFor(defaults),
				"demo with no model: the floor");

		var big = ModelCatalog.applySetup(defaults, new ProviderConfig.Setup(
				"zai-anthropic", "https://api.z.ai/api/anthropic", "glm-5.3-flash", "k"));
		assertEquals(10000, ModelCatalog.budgetFor(big),
				"a 1M context window grounds 10000 chars (1M/100)");

		var huge = new ModelCatalog.Catalog(
				List.of(new ModelCatalog.Provider("p", "P", ModelCatalog.API_OPENAI_COMPAT,
						"http://x", "", ModelCatalog.RETRY_TRANSIENT,
						List.of(new ModelCatalog.ModelSpec("m", "M", 10_000_000, 128_000,
								List.of("text"))))),
				new ModelCatalog.Active("p", "m"));
		assertEquals(32000, ModelCatalog.budgetFor(huge), "the 32000 ceiling");
	}
}
