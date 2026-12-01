package io.github.aayaman.taskflow.demo;

import io.github.aayaman.taskflow.handler.JobContext;
import io.github.aayaman.taskflow.handler.JobHandler;
import tools.jackson.databind.JsonNode;

/**
 * Simulates work: {@code {"millis": 500}} waits half a second, then succeeds.
 * The duration is capped so that a mistake cannot occupy a worker slot for long.
 */
class SleepHandler implements JobHandler {

	static final int MAX_MILLIS = 60_000;

	@Override
	public String type() {
		return "SLEEP";
	}

	@Override
	public void handle(JobContext job) throws InterruptedException {
		JsonNode millis = job.payload().path("millis");
		if (!millis.isIntegralNumber() || !millis.canConvertToInt() || millis.asInt() < 0
				|| millis.asInt() > MAX_MILLIS) {
			throw new IllegalArgumentException("payload.millis must be an integer from 0 to " + MAX_MILLIS);
		}
		Thread.sleep(millis.asInt());
	}

}
