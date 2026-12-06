package io.github.driflux.jboard.collector;

public record ConditionalHeaders(String etag, String lastModified) {

	public static final ConditionalHeaders NONE = new ConditionalHeaders(null, null);

}
