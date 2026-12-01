package io.github.aayaman.taskflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import io.github.aayaman.taskflow.handler.JobContext;
import io.github.aayaman.taskflow.handler.JobHandler;
import io.github.aayaman.taskflow.job.JobApiClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole path through a running application: submit over HTTP, a worker claims and
 * runs the job, and the outcome is visible over HTTP. Also runs a second, worker-only
 * application against the same database to show that workers share the queue.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"taskflow.worker.enabled=true",
		"taskflow.worker.concurrency=2",
		"taskflow.worker.poll-interval=100ms" })
@Import({ TestcontainersConfiguration.class, WorkerEndToEndIT.CountingHandler.class })
class WorkerEndToEndIT {

	private static final Duration TIMEOUT = Duration.ofSeconds(20);

	@Autowired
	private JsonMapper json;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private PostgreSQLContainer postgres;

	// PostgreSQLContainer is a GenericContainer too, so the bean is selected by name.
	@Autowired
	@Qualifier("redisContainer")
	private GenericContainer<?> redis;

	private JobApiClient api;

	@BeforeEach
	void setUp(@Value("${local.server.port}") int port) {
		api = new JobApiClient(port, json);
	}

	@Test
	void sleepJobSucceeds() {
		String id = submit("SLEEP", "{\"millis\": 50}");

		JsonNode job = awaitFinished(id);

		assertThat(job.path("status").asString()).isEqualTo("SUCCEEDED");
		Instant started = Instant.parse(job.path("startedAt").asString());
		Instant finished = Instant.parse(job.path("finishedAt").asString());
		assertThat(Duration.between(started, finished)).isGreaterThanOrEqualTo(Duration.ofMillis(50));
		assertThat(job.path("lastError").isNull()).isTrue();
	}

	@Test
	void failJobFailsWithItsMessage() {
		JsonNode job = awaitFinished(submit("FAIL", "{\"message\": \"payment provider unavailable\"}"));

		assertThat(job.path("status").asString()).isEqualTo("FAILED");
		assertThat(job.path("lastError").asString())
			.isEqualTo("java.lang.IllegalStateException: payment provider unavailable");
	}

	@Test
	void invalidSleepPayloadFailsTheJob() {
		JsonNode job = awaitFinished(submit("SLEEP", "{\"millis\": -5}"));

		assertThat(job.path("status").asString()).isEqualTo("FAILED");
		assertThat(job.path("lastError").asString()).contains("payload.millis must be an integer");
	}

	@Test
	void twoWorkerProcessesShareTheQueueAndRunEachJobOnce() {
		CountingHandler.executions.clear();
		try (ConfigurableApplicationContext secondWorker = startWorkerOnlyInstance()) {
			int jobs = 40;
			IntStream.range(0, jobs).forEach(i -> submit(CountingHandler.TYPE, "{}"));

			await().atMost(TIMEOUT).until(() -> count("SUCCEEDED") == jobs);

			assertThat(CountingHandler.executions).hasSize(jobs)
				.allSatisfy((id, runs) -> assertThat(runs.get()).as("executions of job %s", id).isEqualTo(1));
			assertThat(jdbc.sql("select count(distinct worker_id) from jobs where type = :type")
				.param("type", CountingHandler.TYPE)
				.query(Integer.class)
				.single()).as("distinct workers that ran jobs").isEqualTo(2);
		}
	}

	/**
	 * A second application, as a separate deployment would run it: no web server, worker
	 * role only, connected to the same PostgreSQL and Redis. Command-line arguments take
	 * precedence over application.yml and any local .env file.
	 */
	private ConfigurableApplicationContext startWorkerOnlyInstance() {
		return new SpringApplicationBuilder(TaskflowApplication.class, CountingHandler.class)
			.web(WebApplicationType.NONE)
			.run("--spring.datasource.url=" + postgres.getJdbcUrl(),
					"--spring.datasource.username=" + postgres.getUsername(),
					"--spring.datasource.password=" + postgres.getPassword(),
					"--spring.data.redis.host=" + redis.getHost(),
					"--spring.data.redis.port=" + redis.getMappedPort(6379),
					"--spring.data.redis.password=",
					"--taskflow.worker.enabled=true",
					"--taskflow.worker.concurrency=2",
					"--taskflow.worker.poll-interval=100ms");
	}

	private String submit(String type, String payload) {
		var response = api.submit("{\"type\": \"" + type + "\", \"payload\": " + payload + "}");
		assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
		return json.readTree(response.body()).path("id").asString();
	}

	private JsonNode awaitFinished(String id) {
		await().atMost(TIMEOUT).until(() -> {
			String status = json.readTree(api.get(id).body()).path("status").asString();
			return status.equals("SUCCEEDED") || status.equals("FAILED");
		});
		return json.readTree(api.get(id).body());
	}

	private int count(String status) {
		return jdbc.sql("select count(*) from jobs where type = :type and status = :status")
			.param("type", CountingHandler.TYPE)
			.param("status", status)
			.query(Integer.class)
			.single();
	}

	/**
	 * Counts executions per job across both applications, which share this JVM.
	 */
	@TestConfiguration(proxyBeanMethods = false)
	static class CountingHandler {

		static final String TYPE = "COUNTED_SLEEP";

		static final Map<UUID, AtomicInteger> executions = new ConcurrentHashMap<>();

		@Bean
		JobHandler countingHandler() {
			return new JobHandler() {

				@Override
				public String type() {
					return TYPE;
				}

				@Override
				public void handle(JobContext job) throws InterruptedException {
					executions.computeIfAbsent(job.id(), id -> new AtomicInteger()).incrementAndGet();
					Thread.sleep(100);
				}

			};
		}

	}

}
