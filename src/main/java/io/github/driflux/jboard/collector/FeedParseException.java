package io.github.driflux.jboard.collector;

public class FeedParseException extends RuntimeException {

	FeedParseException(Throwable cause) {
		super(cause.getMessage(), cause);
	}

}
