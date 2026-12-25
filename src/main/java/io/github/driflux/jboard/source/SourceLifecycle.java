package io.github.driflux.jboard.source;

public enum SourceLifecycle {

	ACTIVE, PAUSED, ARCHIVED;

	public boolean canPause() {
		return this == ACTIVE;
	}

	public boolean canResume() {
		return this != ACTIVE;
	}

	public boolean canArchive() {
		return this != ARCHIVED;
	}

	public boolean canCollect() {
		return this != ARCHIVED;
	}

	SourceLifecycle pause() {
		return transition(canPause(), PAUSED);
	}

	SourceLifecycle resume() {
		return transition(canResume(), ACTIVE);
	}

	SourceLifecycle archive() {
		return transition(canArchive(), ARCHIVED);
	}

	private SourceLifecycle transition(boolean allowed, SourceLifecycle next) {
		if (!allowed) {
			throw new IllegalStateException(this + " cannot become " + next);
		}
		return next;
	}

}
