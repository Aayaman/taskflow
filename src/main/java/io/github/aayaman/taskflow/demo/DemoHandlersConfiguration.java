package io.github.aayaman.taskflow.demo;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.aayaman.taskflow.handler.JobHandler;

/**
 * Handlers that make the queue observable locally and in load and failure tests.
 * Disable with {@code taskflow.demo-handlers.enabled=false}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "taskflow.demo-handlers", name = "enabled", havingValue = "true", matchIfMissing = true)
class DemoHandlersConfiguration {

	@Bean
	JobHandler sleepHandler() {
		return new SleepHandler();
	}

	@Bean
	JobHandler failHandler() {
		return new FailHandler();
	}

}
