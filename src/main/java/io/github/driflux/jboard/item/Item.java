package io.github.driflux.jboard.item;

import io.github.driflux.jboard.source.Source;
import io.github.driflux.jboard.tag.Tag;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

@Entity
public class Item {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	private Source source;

	private String guid;

	private String guidHash;

	private String link;

	private String linkHash;

	private String title;

	private String summary;

	private String author;

	private Instant publishedAt;

	private Instant collectedAt;

	@ManyToMany
	@JoinTable(name = "item_tag", joinColumns = @JoinColumn(name = "item_id"), inverseJoinColumns = @JoinColumn(name = "tag_id"))
	private Set<Tag> tags = new HashSet<>();

	protected Item() {
	}

	public Item(Source source, String guid, String link, String title, String summary, String author,
			Instant publishedAt, Instant collectedAt) {
		this.source = source;
		this.guid = guid;
		this.guidHash = Sha256.hex(guid);
		this.link = link;
		this.linkHash = Sha256.hex(link);
		this.title = title;
		this.summary = summary;
		this.author = author;
		this.publishedAt = publishedAt;
		this.collectedAt = collectedAt;
	}

	public void addTag(Tag tag) {
		tags.add(tag);
	}

	public String getGuidHash() {
		return guidHash;
	}

	public String getLinkHash() {
		return linkHash;
	}

	public String getTitle() {
		return title;
	}

	public String getLink() {
		return link;
	}

	public Instant getCollectedAt() {
		return collectedAt;
	}

	public Set<Tag> getTags() {
		return Set.copyOf(tags);
	}

}
