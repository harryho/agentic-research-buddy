package agent;

/**
 * The endpoint answered with a client error (4xx): bad key, bad request, rate limit.
 * This is a refusal, not a transient - the retry loop must surface it immediately,
 * because waiting cannot fix a wrong key.
 */
public class ProviderRefusalException extends IllegalStateException {

	public ProviderRefusalException(String message) {
		super(message);
	}
}
