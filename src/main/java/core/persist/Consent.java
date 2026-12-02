package core.persist;

/**
 * The human's answer to a destructive library question. The caller supplies the
 * implementation - a confirmation dialog in the app, a scripted answer in a test - so a
 * destructive operation cannot run without the library actually asking.
 */
public interface Consent {

	/** True when the human agreed to the question; false leaves everything untouched. */
	boolean granted(String question);
}
