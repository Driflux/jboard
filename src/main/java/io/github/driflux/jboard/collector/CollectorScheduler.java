package io.github.driflux.jboard.collector;

import static io.github.driflux.jboard.source.QSource.source;

import com.querydsl.jpa.impl.JPAQueryFactory;
import io.github.driflux.jboard.source.SourceLifecycle;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CollectorScheduler {

	static final int MAX_CONCURRENT_FETCHES = 8;

	private static final Logger log = LoggerFactory.getLogger(CollectorScheduler.class);

	private final JPAQueryFactory queryFactory;

	private final FeedCollector collector;

	private final Clock clock;

	CollectorScheduler(JPAQueryFactory queryFactory, FeedCollector collector, Clock clock) {
		this.queryFactory = queryFactory;
		this.collector = collector;
		this.clock = clock;
	}

	@Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
	public void collectDue() {
		List<Long> due = queryFactory.select(source.id)
			.from(source)
			.where(source.lifecycle.eq(SourceLifecycle.ACTIVE), source.nextFetchAt.loe(clock.instant()))
			.orderBy(source.nextFetchAt.asc())
			.fetch();
		Semaphore permits = new Semaphore(MAX_CONCURRENT_FETCHES);
		try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
			for (Long sourceId : due) {
				executor.submit(() -> {
					permits.acquireUninterruptibly();
					try {
						collector.collectIfDue(sourceId);
					}
					catch (RuntimeException e) {
						log.error("collect crashed source={}", sourceId, e);
					}
					finally {
						permits.release();
					}
				});
			}
		}
	}

}
