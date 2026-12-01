package io.github.aayaman.taskflow.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.github.aayaman.taskflow.handler.JobContext;
import tools.jackson.databind.json.JsonMapper;

class DemoHandlersTest {

	private final JsonMapper json = JsonMapper.builder().build();

	private final SleepHandler sleep = new SleepHandler();

	private final FailHandler fail = new FailHandler();

	@Test
	void sleepWaitsForTheRequestedDuration() throws Exception {
		long start = System.nanoTime();

		sleep.handle(job("{\"millis\": 100}"));

		assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(100));
	}

	@Test
	void sleepAcceptsZero() throws Exception {
		sleep.handle(job("{\"millis\": 0}"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{\"millis\": -1}", "{\"millis\": 60001}", "{\"millis\": 1.5}",
			"{\"millis\": \"100\"}", "{\"millis\": 99999999999}" })
	void sleepRejectsInvalidDuration(String payload) {
		assertThatIllegalArgumentException().isThrownBy(() -> sleep.handle(job(payload)))
			.withMessage("payload.millis must be an integer from 0 to 60000");
	}

	@Test
	void failThrowsTheGivenMessage() {
		assertThatIllegalStateException().isThrownBy(() -> fail.handle(job("{\"message\": \"boom\"}")))
			.withMessage("boom");
	}

	@Test
	void failHasADefaultMessage() {
		assertThatIllegalStateException().isThrownBy(() -> fail.handle(job("{}"))).withMessage("Demo failure");
	}

	@Test
	void typesAreFixed() {
		assertThat(sleep.type()).isEqualTo("SLEEP");
		assertThat(fail.type()).isEqualTo("FAIL");
	}

	private JobContext job(String payload) {
		return new JobContext(UUID.randomUUID(), json.readTree(payload));
	}

}
