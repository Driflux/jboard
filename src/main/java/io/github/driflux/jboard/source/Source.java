package io.github.driflux.jboard.source;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

@Entity
public class Source {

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

	public Long getId() {
		return id;
	}

}
