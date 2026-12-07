package net.talaatharb.healthcatalog.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class CatalogImportConfiguration {

	@Bean
	public ThreadPoolTaskExecutor catalogImportExecutor() {
		return importExecutor("catalog-import-");
	}

	@Bean
	public ThreadPoolTaskExecutor protocolImportExecutor() {
		return importExecutor("protocol-import-");
	}

	private ThreadPoolTaskExecutor importExecutor(String prefix) {
		var executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(1);
		executor.setMaxPoolSize(1);
		executor.setQueueCapacity(0);
		executor.setThreadNamePrefix(prefix);
		executor.setWaitForTasksToCompleteOnShutdown(true);
		executor.setAwaitTerminationSeconds(30);
		return executor;
	}
}
