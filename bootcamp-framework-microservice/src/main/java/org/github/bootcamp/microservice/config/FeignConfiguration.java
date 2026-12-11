package org.github.bootcamp.microservice.config;

import org.github.bootcamp.microservice.feign.ProducerCaller;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Configuration;

/**
 * Without an explicit package, {@code @EnableFeignClients} scans only this class's own package
 * ({@code config}), so the clients in {@code feign} were never registered.
 *
 * @author zhuling
 */
@Configuration
@EnableFeignClients(basePackageClasses = ProducerCaller.class)
public class FeignConfiguration {}
