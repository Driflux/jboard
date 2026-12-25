package io.github.driflux.jboard.admin;

import java.util.function.Supplier;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;

final class UniqueConflicts {

	private UniqueConflicts() {
	}

	static <T> T retryingOnce(Supplier<T> attempt) {
		try {
			return attempt.get();
		}
		catch (RuntimeException e) {
			if (!isUniqueViolation(e)) {
				throw e;
			}
			return attempt.get();
		}
	}

	private static boolean isUniqueViolation(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException violation && violation.getKind() == ConstraintKind.UNIQUE) {
				return true;
			}
		}
		return false;
	}

}
