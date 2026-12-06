package io.github.driflux.jboard.tag;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

@Entity
public class TagRule {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private String keyword;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	private Tag tag;

	protected TagRule() {
	}

	public TagRule(String keyword, Tag tag) {
		this.keyword = keyword;
		this.tag = tag;
	}

}
