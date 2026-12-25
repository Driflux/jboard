package io.github.driflux.jboard.collector;

public final class RequestBudget {

	private int remaining;

	private RequestBudget(int remaining) {
		this.remaining = remaining;
	}

	public static RequestBudget of(int requests) {
		return new RequestBudget(requests);
	}

	synchronized boolean take() {
		if (remaining == 0) {
			return false;
		}
		remaining--;
		return true;
	}

	synchronized int remaining() {
		return remaining;
	}

}
