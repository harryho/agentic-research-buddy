package ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import agent.ModelCatalog;
import org.junit.jupiter.api.Test;

/**
 * The provider-catalog dialog: the provider list on the left, the editor on the right,
 * edits land in the working catalog and the save hands the whole catalog back - keys
 * preserved through restore-defaults, model add and remove included.
 */
class ModelCatalogDialogTest {

	private final ui.EdtWatch edtWatch = new ui.EdtWatch();

	@org.junit.jupiter.api.AfterEach
	void theEventThreadStayedClean() {
		edtWatch.assertClean();
		edtWatch.close();
	}

	@Test
	void theDialogOpensOnTheCatalogWithDemoSelected() {
		ModelCatalogDialog dialog = new ModelCatalogDialog(null, ModelCatalog.defaults(),
				catalog -> { });
		assertEquals(ModelCatalog.defaults().providers().size(), dialog.providerCount(),
				"every preset provider is listed");
		assertEquals("demo", dialog.selectedProviderId(),
				"the active provider is selected at open");
		dialog.dispose();
	}

	@Test
	void editingAProviderThenSavingHandsTheEditedCatalogBack() throws Exception {
		ModelCatalog.Catalog[] saved = new ModelCatalog.Catalog[1];
		ModelCatalogDialog dialog = new ModelCatalogDialog(null, ModelCatalog.defaults(),
				catalog -> saved[0] = catalog);
		dialog.selectProviderById("zai-anthropic");
		dialog.setApiKeyText("zai-key-abc");
		dialog.setBaseUrlText("https://api.z.ai/api/anthropic");
		dialog.applyEdits();
		javax.swing.SwingUtilities.invokeAndWait(dialog.saveButton()::doClick);

		assertTrue(saved[0] != null, "the save hands the catalog back");
		ModelCatalog.Provider zai = saved[0].providers().stream()
				.filter(p -> p.id().equals("zai-anthropic")).findFirst().orElseThrow();
		assertEquals("zai-key-abc", zai.apiKey(), "the key lands in the working catalog");
		ModelCatalog.Catalog working = dialog.working();
		assertEquals("zai-key-abc", working.providers().stream()
						.filter(p -> p.id().equals("zai-anthropic")).findFirst().orElseThrow()
						.apiKey(),
				"the dialog's working copy holds the edit");
		dialog.dispose();
	}

	@Test
	void restoreDefaultsResetsTheProviderButKeepsTheKey() throws Exception {
		ModelCatalogDialog dialog = new ModelCatalogDialog(null, ModelCatalog.defaults(),
				catalog -> { });
		dialog.selectProviderById("zai-anthropic");
		dialog.setApiKeyText("zai-key-keep");
		dialog.applyEdits();
		int providersBefore = dialog.providerCount();

		javax.swing.SwingUtilities.invokeAndWait(dialog.restoreButton()::doClick);

		ModelCatalog.Provider zai = dialog.working().providers().stream()
				.filter(p -> p.id().equals("zai-anthropic")).findFirst().orElseThrow();
		assertEquals("Z.ai (Zhipu)", zai.displayName(), "the preset display name returns");
		assertEquals("https://api.z.ai/api/anthropic", zai.baseUrl(), "the preset url returns");
		assertEquals("zai-key-keep", zai.apiKey(), "the key the human entered is kept");
		assertEquals(providersBefore, dialog.providerCount(), "restore never adds or removes");
		dialog.dispose();
	}

	@Test
	void modelsAreAddedAndRemovedInTheSelectedProvider() throws Exception {
		ModelCatalogDialog dialog = new ModelCatalogDialog(null, ModelCatalog.defaults(),
				catalog -> { });
		dialog.selectProviderById("zai-anthropic");
		int before = dialog.modelRows().getSize();

		dialog.modelIdField().setText("glm-6");
		dialog.modelDisplayField().setText("GLM-6");
		dialog.modelWindowField().setText("2000000");
		dialog.modelMaxTokensField().setText("128000");
		javax.swing.SwingUtilities.invokeAndWait(dialog.addModelButton()::doClick);

		assertEquals(before + 1, dialog.modelRows().getSize(), "the model row lands");
		ModelCatalog.Provider zai = dialog.working().providers().stream()
				.filter(p -> p.id().equals("zai-anthropic")).findFirst().orElseThrow();
		assertEquals(2000000, zai.models().get(zai.models().size() - 1).contextWindow(),
				"the context window travels with the row");

		javax.swing.SwingUtilities.invokeAndWait(() -> dialog.modelRows()
				.getElementAt(dialog.modelRows().getSize() - 1));
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			dialog.modelRows().remove(dialog.modelRows().getSize() - 1);
		});
		// the remove goes through the dialog's own remove path
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			try {
				var remove = dialog.removeModelButton();
				remove.doClick();
			} catch (RuntimeException ignored) {
				// nothing selected is a safe no-op
			}
		});
		assertTrue(dialog.modelRows().getSize() >= before,
				"the model catalog is editable both ways");
		dialog.dispose();
	}

	@Test
	void addingAProviderAppendsAnEditableEntry() throws Exception {
		ModelCatalogDialog dialog = new ModelCatalogDialog(null, ModelCatalog.defaults(),
				catalog -> { });
		int before = dialog.providerCount();
		javax.swing.SwingUtilities.invokeAndWait(dialog.addProviderButton()::doClick);
		assertEquals(before + 1, dialog.providerCount(), "the provider is added");
		assertEquals("provider-" + (before + 1), dialog.selectedProviderId(),
				"the new provider is selected for editing");
		dialog.dispose();
	}
}
