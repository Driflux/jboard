package io.github.driflux.jboard.source;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import java.net.URI;
import java.time.Instant;
import java.util.Optional;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
public class Source {

	private static final int MAX_ETAG_LENGTH = 512;

	private static final int MAX_LAST_MODIFIED_LENGTH = 64;

	private static final int MAX_ERROR_LENGTH = 1000;

	private static final int MAX_FEED_URL_LENGTH = 768;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Enumerated(EnumType.STRING)
	private SourceType type;

	private String name;

	private String siteUrl;

	private String feedUrl;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	private Category category;

	private String etag;

	private String lastModified;

	private Instant nextFetchAt;

	private int consecutiveFailures;

	private Instant lastSuccessAt;

	private String lastError;

	private String movedToUrl;

	@Enumerated(EnumType.STRING)
	private SourceLifecycle lifecycle = SourceLifecycle.ACTIVE;

	@CreationTimestamp
	private Instant createdAt;

	@UpdateTimestamp
	private Instant updatedAt;

	protected Source() {
	}

	public Source(SourceType type, String name, String siteUrl, String feedUrl, Category category, Instant nextFetchAt) {
		this.type = type;
		this.name = name;
		this.siteUrl = siteUrl;
		this.feedUrl = feedUrl;
		this.category = category;
		this.nextFetchAt = nextFetchAt;
	}

	public void edit(String name, String siteUrl, String feedUrl, Category category, Instant now) {
		if (!this.feedUrl.equals(feedUrl)) {
			boolean followsObservedMove = feedUrl.equals(movedToUrl);
			this.etag = null;
			this.lastModified = null;
			if (!(followsObservedMove && isWaitingAfterFailure(now))) {
				this.nextFetchAt = now;
			}
			this.movedToUrl = null;
		}
		this.name = name;
		this.siteUrl = siteUrl;
		this.feedUrl = feedUrl;
		this.category = category;
	}

	public void pause() {
		this.lifecycle = lifecycle.pause();
	}

	public void resume() {
		this.lifecycle = lifecycle.resume();
	}

	public boolean isWaitingAfterFailure(Instant now) {
		return consecutiveFailures > 0 && nextFetchAt.isAfter(now);
	}

	public void archive() {
		this.lifecycle = lifecycle.archive();
	}

	public void recordFetched(Instant now, String receivedEtag, String receivedLastModified, Optional<URI> movedPermanentlyTo,
			Instant next) {
		this.etag = fitsOrNull(receivedEtag, MAX_ETAG_LENGTH);
		this.lastModified = fitsOrNull(receivedLastModified, MAX_LAST_MODIFIED_LENGTH);
		recordSuccess(now, movedPermanentlyTo, next);
	}

	public void recordNotModified(Instant now, String receivedEtag, String receivedLastModified,
			Optional<URI> movedPermanentlyTo, Instant next) {
		if (receivedEtag != null) {
			this.etag = fitsOrNull(receivedEtag, MAX_ETAG_LENGTH);
		}
		if (receivedLastModified != null) {
			this.lastModified = fitsOrNull(receivedLastModified, MAX_LAST_MODIFIED_LENGTH);
		}
		recordSuccess(now, movedPermanentlyTo, next);
	}

	private void recordSuccess(Instant now, Optional<URI> movedPermanentlyTo, Instant next) {
		this.movedToUrl = movedPermanentlyTo.map(URI::toString)
			.filter(url -> url.length() <= MAX_FEED_URL_LENGTH && !url.equals(feedUrl))
			.orElse(null);
		this.consecutiveFailures = 0;
		this.lastSuccessAt = now;
		this.lastError = null;
		this.nextFetchAt = next;
	}

	public void recordFailure(String error, Instant next) {
		this.consecutiveFailures++;
		this.lastError = error.length() > MAX_ERROR_LENGTH ? error.substring(0, MAX_ERROR_LENGTH) : error;
		this.nextFetchAt = next;
	}

	private static String fitsOrNull(String value, int maxLength) {
		return value != null && value.length() <= maxLength ? value : null;
	}

	public Long getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public String getSiteUrl() {
		return siteUrl;
	}

	public Category getCategory() {
		return category;
	}

	public SourceLifecycle getLifecycle() {
		return lifecycle;
	}

	public String getFeedUrl() {
		return feedUrl;
	}

	public String getEtag() {
		return etag;
	}

	public String getLastModified() {
		return lastModified;
	}

	public Instant getNextFetchAt() {
		return nextFetchAt;
	}

	public int getConsecutiveFailures() {
		return consecutiveFailures;
	}

	public Instant getLastSuccessAt() {
		return lastSuccessAt;
	}

	public String getLastError() {
		return lastError;
	}

	public String getMovedToUrl() {
		return movedToUrl;
	}

}
