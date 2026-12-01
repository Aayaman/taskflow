package io.github.aayaman.taskflow.demo;

import io.github.aayaman.taskflow.handler.JobContext;
import io.github.aayaman.taskflow.handler.JobHandler;

/**
 * Always fails, with {@code payload.message} if given. For trying out failure handling.
 */
class FailHandler implements JobHandler {

	@Override
	public String type() {
		return "FAIL";
	}

	@Override
	public void handle(JobContext job) {
		String message = job.payload().path("message").asString("");
		throw new IllegalStateException(message.isEmpty() ? "Demo failure" : message);
	}

}
