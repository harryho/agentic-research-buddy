package agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The provider catalog: several named providers, each with an API shape, a base URL, a
 * local-only key, a retry policy, and its own model catalog; one provider + model is
 * active and the chat follows it. The file lives in the workspace's config directory and
 * the keys never leave it. A pre-catalog single setup migrates into a one-provider
 * catalog without losing the saved key; with no saved setup the shipped presets are the
 * starting point.
 */
public final class ModelCatalog {

	public static final String API_OPENAI_COMPAT = "openai-compat";
	public static final String API_ANTHROPIC_MESSAGES = "anthropic-messages";
	public static final String RETRY_TRANSIENT = "transient";
	public static final String RETRY_OFF = "off";

	/** One model in a provider's catalog. */
	public record ModelSpec(String id, String displayName, long contextWindow, long maxTokens,
			List<String> input) {
	}

	/** One configured provider. The key is local-only; the UI masks it. */
	public record Provider(String id, String displayName, String api, String baseUrl,
			String apiKey, String retry, List<ModelSpec> models) {

		public String maskedKey() {
			return apiKey == null || apiKey.isEmpty() ? ""
					: apiKey.substring(0, Math.min(3, apiKey.length())) + "…";
		}
	}

	/** The active provider + model the chat follows. */
	public record Active(String provider, String model) {
	}

	/** The whole catalog: the providers and who is active. */
	public record Catalog(List<Provider> providers, Active active) {
	}

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private ModelCatalog() {
	}

	public static Path defaultPath(Path workspace) {
		return workspace.resolve("config").resolve("models.json");
	}

	/** The pre-catalog single setup, the migration source. */
	public static Path legacyPath(Path workspace) {
		return workspace.resolve("config").resolve("model-setup.json");
	}

	/** Loads the catalog: the file, the migrated legacy setup, or the shipped presets. */
	public static Catalog load(Path catalogPath, Path legacyPath) {
		if (Files.exists(catalogPath)) {
			try {
				return mergeShipped(MAPPER.readValue(catalogPath.toFile(), Catalog.class));
			} catch (IOException unreadable) {
				return defaults();
			}
		}
		Optional<ProviderConfig.Setup> legacy = ProviderConfig.load(legacyPath);
		if (legacy.isPresent()) {
			Catalog migrated = migrate(legacy.get());
			try {
				save(catalogPath, migrated);
			} catch (IOException writeFailure) {
				throw new ModelCatalog.UncheckedIOException(writeFailure);
			}
			return migrated;
		}
		return defaults();
	}

	/**
	 * New shipped presets fold into an existing saved catalog: a provider id the file
	 * does not know (claude, openai, ...) appears with its shipped models and an empty
	 * key; everything the user saved — keys, edits, the active selection — is preserved.
	 * A saved provider with the same id always wins: the file is the user's record.
	 */
	private static Catalog mergeShipped(Catalog saved) {
		List<Provider> merged = new ArrayList<>(saved.providers());
		for (Provider shipped : defaults().providers()) {
			if (merged.stream().noneMatch(p -> p.id().equals(shipped.id()))) {
				merged.add(shipped);
			}
		}
		return new Catalog(merged, saved.active());
	}

	public static void save(Path catalogPath, Catalog catalog) throws IOException {
		Files.createDirectories(catalogPath.getParent());
		MAPPER.writerWithDefaultPrettyPrinter().writeValue(catalogPath.toFile(), catalog);
	}

	/**
	 * A pre-catalog setup becomes a one-provider catalog: the key, the base URL and the
	 * model carry over intact, the model becomes the active one, and the provider's model
	 * catalog holds that model with a sensible default window.
	 */
	public static Catalog migrate(ProviderConfig.Setup setup) {
		List<ModelSpec> models = new ArrayList<>();
		String model = setup.model() == null || setup.model().isBlank() ? "" : setup.model();
		if (!model.isEmpty()) {
			models.add(new ModelSpec(model, model, 200_000, 8_000, List.of("text")));
		}
		String id = setup.provider() == null || setup.provider().isBlank() ? "demo"
				: setup.provider();
		String displayName = switch (id) {
			case "demo" -> "Offline demo (no key)";
			case API_OPENAI_COMPAT -> "OpenAI-compatible (migrated)";
			default -> id + " (migrated)";
		};
		String api = "demo".equals(id) ? "demo"
				: ModelCatalog.API_ANTHROPIC_MESSAGES.equals(id) ? ModelCatalog.API_ANTHROPIC_MESSAGES
				: API_OPENAI_COMPAT;
		Provider provider = new Provider(id, displayName, api,
				setup.baseUrl() == null ? "" : setup.baseUrl(),
				setup.apiKey() == null ? "" : setup.apiKey(),
				RETRY_TRANSIENT, models);
		return new Catalog(new ArrayList<>(List.of(provider)), new Active(id, model));
	}

	/** The shipped starting point: the known providers, keys empty, demo active. */
	public static Catalog defaults() {
		List<Provider> providers = new ArrayList<>();
		providers.add(new Provider("demo", "Offline demo (no key)", "demo", "", "",
				RETRY_OFF, List.of()));
		// first-party paid APIs (the human's ask, 2026-12-06): model ids grounded in the
		// providers' own model docs on 2026-12-06 - claude via the anthropic-messages
		// shape (baseUrl WITHOUT /v1: the adapter appends /v1/messages), openai via the
		// chat-completions shape (baseUrl WITH /v1: the adapter appends /chat/completions)
		providers.add(new Provider("claude", "Claude (Anthropic)", API_ANTHROPIC_MESSAGES,
				"https://api.anthropic.com", "", RETRY_TRANSIENT,
				List.of(model("claude-fable-5-2", "Claude Fable 5.2", 1_000_000, 128_000),
						model("claude-opus-5-5", "Claude Opus 5.5", 1_000_000, 128_000),
						model("claude-sonnet-5-5", "Claude Sonnet 5.5", 1_000_000, 128_000),
						model("claude-haiku-5-5", "Claude Haiku 5.5", 1_000_000, 128_000))));
		providers.add(new Provider("openai", "OpenAI", API_OPENAI_COMPAT,
				"https://api.openai.com/v1", "", RETRY_TRANSIENT,
				List.of(model("gpt-6.2-astra", "GPT-6.2 Astra", 1_050_000, 128_000),
						model("gpt-6.2-sol", "GPT-6.2 Sol", 1_050_000, 128_000),
						model("gpt-6.1-terra", "GPT-6.1 Terra", 1_050_000, 128_000),
						model("gpt-6-luna", "GPT-6 Luna", 1_050_000, 128_000))));
		providers.add(new Provider("zai-anthropic", "Z.ai (Zhipu)", API_ANTHROPIC_MESSAGES,
				"https://api.z.ai/api/anthropic", "", RETRY_TRANSIENT,
				List.of(model("glm-5.3", "GLM-5.3", 1_000_000, 128_000),
						model("glm-5.3-flash", "GLM-5.3-Flash", 1_000_000, 128_000),
						model("glm-5.4", "GLM-5.4", 1_000_000, 128_000))));
		providers.add(new Provider("deepseek", "DeepSeek", API_ANTHROPIC_MESSAGES,
				"https://api.deepseek.com/anthropic", "", RETRY_TRANSIENT,
				List.of(model("deepseek-flash", "DeepSeek-V4.1-Flash", 1_048_576, 1_048_576),
						model("deepseek-v4-pro", "DeepSeek-V4-Pro", 1_048_576, 1_048_576))));
		providers.add(new Provider("kimi", "Kimi (Moonshot)", API_ANTHROPIC_MESSAGES,
				"https://api.moonshot.ai/anthropic", "", RETRY_TRANSIENT,
				List.of(model("kimi-k2.7-code", "Kimi K2.7 Code", 262_144, 32_768),
						model("kimi-k3", "Kimi K3 1M", 1_048_576, 32_768))));
		providers.add(new Provider("mimo", "Mimo (Xiaomi)", API_ANTHROPIC_MESSAGES,
				"https://token-plan-sgp.xiaomimimo.com/anthropic", "", RETRY_TRANSIENT,
				List.of(model("mimo-v2.6-pro", "Mimo V2.6 Pro", 1_000_000, 128_000),
						model("mimo-v2.6-flash", "Mimo V2.6 Flash", 1_000_000, 128_000))));
		providers.add(new Provider("minimax", "MiniMax", API_ANTHROPIC_MESSAGES,
				"https://api.minimax.io/anthropic", "", RETRY_TRANSIENT,
				List.of(model("MiniMax-M3.1-Flash", "MiniMax M3.1 Flash", 1_000_000, 131_072))));
		providers.add(new Provider("openrouter", "OpenRouter", API_ANTHROPIC_MESSAGES,
				"https://openrouter.ai/api", "", RETRY_TRANSIENT,
				List.of(model("anthropic/claude-sonnet-5.5", "Claude Sonnet 5.5", 1_000_000, 128_000),
						model("anthropic/claude-opus-5.5", "Claude Opus 5.5", 1_000_000, 128_000),
						model("openai/gpt-6.2-astra", "GPT-6.2 Astra", 1_050_000, 128_000),
						model("openai/gpt-6.2-sol", "GPT-6.2 Sol", 1_050_000, 128_000),
						model("z-ai/glm-5.3-flash", "GLM-5.3-Flash", 1_048_576, 128_000),
						model("z-ai/glm-5.3", "GLM-5.3", 1_048_576, 128_000),
						model("moonshotai/kimi-k3", "Kimi K3", 1_048_576, 32_768),
						model("deepseek/deepseek-v4-pro", "DeepSeek-V4-Pro", 1_048_576, 1_048_576),
						model("minimax/minimax-m3.1-flash", "MiniMax M3.1 Flash", 1_048_576, 131_072))));
		// OpenCode Zen: one gateway, three protocols - this row speaks the one the
		// studio speaks (chat/completions, Bearer). Zen's GPT and Gemini models live
		// on endpoints the studio does not speak yet (responses / google), so they are
		// deliberately absent. Model ids carry no vendor prefix in direct requests.
		providers.add(new Provider("opencode", "OpenCode Zen", API_OPENAI_COMPAT,
				"https://opencode.ai/zen/v1", "", RETRY_TRANSIENT,
				List.of(model("glm-5.3-flash", "GLM-5.3-Flash", 1_048_576, 128_000),
						model("glm-5.3", "GLM-5.3", 1_048_576, 128_000),
						model("kimi-k3", "Kimi K3", 1_048_576, 32_768),
						model("kimi-k2.7-code", "Kimi K2.7 Code", 262_144, 32_768),
						model("deepseek-v4-pro", "DeepSeek-V4-Pro", 1_048_576, 1_048_576),
						model("deepseek-v4.1-flash", "DeepSeek-V4.1-Flash", 1_048_576, 1_048_576),
						model("minimax-m3", "MiniMax M3", 1_048_576, 131_072),
						model("big-pickle", "Big Pickle (free)", 200_000, 32_768))));
		// Kilo AI Gateway: OpenAI-compatible, Bearer key, no /v1 in the base. Its model
		// ids and context windows were read from the gateway's own (auth-free) model
		// list - 460 models; the shipped rows are the ones a flow-builder wants.
		providers.add(new Provider("kilo", "Kilo Gateway (Kilo AI)", API_OPENAI_COMPAT,
				"https://api.kilo.ai/api/gateway", "", RETRY_TRANSIENT,
				List.of(model("anthropic/claude-sonnet-5.5", "Claude Sonnet 5.5", 1_000_000, 128_000),
						model("anthropic/claude-opus-5.5", "Claude Opus 5.5", 1_000_000, 128_000),
						model("openai/gpt-6.2-astra", "GPT-6.2 Astra", 1_050_000, 128_000),
						model("openai/gpt-6.2-sol", "GPT-6.2 Sol", 1_050_000, 128_000),
						model("z-ai/glm-5.3-flash", "GLM-5.3-Flash", 1_048_576, 128_000),
						model("moonshotai/kimi-k3", "Kimi K3", 1_048_576, 32_768),
						model("deepseek/deepseek-v4-pro", "DeepSeek-V4-Pro", 1_048_576, 1_048_576),
						model("minimax/minimax-m3", "MiniMax M3", 1_048_576, 131_072),
						model("kilo-auto/free", "Kilo free router", 256_000, 32_768))));
		providers.add(new Provider("openai-compat", "OpenAI-compatible (custom)",
				API_OPENAI_COMPAT, "https://api.openai.com/v1", "", RETRY_TRANSIENT,
				List.of(model("gpt-4o-mini", "GPT-4o mini", 128_000, 16_384))));
		providers.add(new Provider("lm-studio", "LM Studio (local)", API_OPENAI_COMPAT,
				"http://localhost:1234/v1", "", RETRY_OFF, List.of()));
		providers.add(new Provider("ollama", "Ollama (local)", API_OPENAI_COMPAT,
				"http://localhost:11434/v1", "", RETRY_OFF, List.of()));
		return new Catalog(providers, new Active("demo", ""));
	}

	private static ModelSpec model(String id, String displayName, long contextWindow,
			long maxTokens) {
		return new ModelSpec(id, displayName, contextWindow, maxTokens, List.of("text"));
	}

	/**
	 * The active provider, as the setup view the session and the adapters consume: the
	 * provider id doubles as the legacy api name (demo / openai-compat /
	 * anthropic-messages), so the rest of the studio keeps one shape.
	 */
	public static Optional<ProviderConfig.Setup> activeSetup(Catalog catalog) {
		if (catalog == null || catalog.active() == null) {
			return Optional.empty();
		}
		String id = catalog.active().provider();
		return catalog.providers().stream().filter(p -> p.id().equals(id)).findFirst()
				.map(p -> new ProviderConfig.Setup(p.api(), p.baseUrl(), catalog.active().model(),
						p.apiKey()));
	}

	/**
	 * Applies a setup view into the catalog: the matching provider entry is updated (key,
	 * base URL, active model) and made active; a provider no entry matches is appended.
	 */
	public static Catalog applySetup(Catalog catalog, ProviderConfig.Setup setup) {
		List<Provider> providers = new ArrayList<>(catalog.providers());
		String id = setup.provider() == null || setup.provider().isBlank() ? "demo"
				: setup.provider();
		int at = -1;
		for (int i = 0; i < providers.size(); i++) {
			if (providers.get(i).id().equals(id)) {
				at = i;
				break;
			}
		}
		String model = setup.model() == null ? "" : setup.model();
		if (at >= 0) {
			Provider existing = providers.get(at);
			List<ModelSpec> models = new ArrayList<>(existing.models());
			if (!model.isEmpty() && models.stream().noneMatch(m -> m.id().equals(model))) {
				models.add(new ModelSpec(model, model, 200_000, 8_000, List.of("text")));
			}
			providers.set(at, new Provider(existing.id(), existing.displayName(),
					existing.api(), setup.baseUrl() == null ? existing.baseUrl() : setup.baseUrl(),
					setup.apiKey() == null ? existing.apiKey() : setup.apiKey(),
					existing.retry(), models));
		} else if (!"demo".equals(id)) {
			providers.add(new Provider(id, id, setup.provider(), setup.baseUrl(),
					setup.apiKey() == null ? "" : setup.apiKey(), RETRY_TRANSIENT,
					model.isEmpty() ? List.of()
							: List.of(new ModelSpec(model, model, 200_000, 8_000, List.of("text")))));
		}
		return new Catalog(providers, new Active(id, model));
	}

	/**
	 * The grounding budget for the active model: a share of its context window, clamped to
	 * a floor and a ceiling - a bigger window must not mean an unbounded prompt, and a
	 * small one must still ground enough to be useful.
	 */
	public static int budgetFor(Catalog catalog) {
		long contextWindow = 0;
		if (catalog != null && catalog.active() != null) {
			String id = catalog.active().provider();
			String model = catalog.active().model();
			for (Provider provider : catalog.providers()) {
				if (provider.id().equals(id)) {
					for (ModelSpec spec : provider.models()) {
						if (spec.id().equals(model)) {
							contextWindow = spec.contextWindow();
						}
					}
				}
			}
		}
		if (contextWindow <= 0) {
			return 4000;
		}
		return (int) Math.max(4000, Math.min(32_000, contextWindow / 100));
	}

	/** The retry policy of the active provider (bounded transient by default). */
	public static String retryFor(Catalog catalog) {
		if (catalog == null || catalog.active() == null) {
			return RETRY_TRANSIENT;
		}
		String id = catalog.active().provider();
		return catalog.providers().stream().filter(p -> p.id().equals(id)).findFirst()
				.map(Provider::retry).orElse(RETRY_TRANSIENT);
	}

	/** The active model's output budget in tokens (0 when unknown - callers default it). */
	public static int maxTokensFor(Catalog catalog) {
		if (catalog == null || catalog.active() == null) {
			return 8192;
		}
		String id = catalog.active().provider();
		String model = catalog.active().model();
		for (Provider provider : catalog.providers()) {
			if (provider.id().equals(id)) {
				for (ModelSpec spec : provider.models()) {
					if (spec.id().equals(model)) {
						return (int) Math.min(Integer.MAX_VALUE, spec.maxTokens());
					}
				}
			}
		}
		return 8192;
	}

	public static class UncheckedIOException extends RuntimeException {

		public UncheckedIOException(IOException cause) {
			super(cause);
		}
	}
}
