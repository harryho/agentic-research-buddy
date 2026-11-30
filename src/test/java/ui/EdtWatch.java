package ui;

import java.util.ArrayList;
import java.util.List;

/**
 * Fails a test when the Swing event thread throws anything under it: paint paths must
 * never throw, and a gate that only checks exit codes is blind to exactly that. Install
 * in a setup step, assert clean in teardown. Only event-thread faults are recorded -
 * worker-thread failures already reach their callers.
 */
public final class EdtWatch implements AutoCloseable {

	private final List<String> seen = new ArrayList<>();

	private final Thread.UncaughtExceptionHandler previous;

	public EdtWatch() {
		previous = Thread.getDefaultUncaughtExceptionHandler();
		Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
			if (thread.getName().startsWith("AWT-EventQueue")) {
				synchronized (seen) {
					seen.add(thread.getName() + ": " + throwable);
				}
			}
			if (previous != null) {
				previous.uncaughtException(thread, throwable);
			}
		});
	}

	/** Passes only when the event thread stayed clean for the whole watch. */
	public void assertClean() {
		synchronized (seen) {
			assertTrue(seen.isEmpty(), "the event thread threw during the test: " + seen);
		}
	}

	@Override
	public void close() {
		Thread.setDefaultUncaughtExceptionHandler(previous);
	}

	private static void assertTrue(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
