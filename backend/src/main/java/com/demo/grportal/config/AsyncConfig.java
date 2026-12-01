package com.demo.grportal.config;

import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Bound process-local work and reject overflow rather than blocking HTTP threads. */
@Configuration
@EnableAsync
public class AsyncConfig {
    /** Create the named finite worker pool with explicit overflow rejection. */
    @Bean(name="disbursementExecutor")
    public ThreadPoolTaskExecutor disbursementExecutor(
            @Value("${loan.disbursement.pool-size:4}") int size,
            @Value("${loan.disbursement.queue-capacity:64}") int capacity) {
        if(size<1 || capacity<1) throw new IllegalArgumentException("Invalid worker capacity.");
        var executor=new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(size);executor.setMaxPoolSize(size);executor.setQueueCapacity(capacity);
        executor.setThreadNamePrefix("disbursement-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        return executor;
    }
}
