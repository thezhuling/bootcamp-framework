package org.github.bootcamp.microservice;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.github.bootcamp.dto.UserListRequestDto;
import org.github.bootcamp.microservice.feign.ProducerCaller;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.context.ShutdownEndpoint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * Loads the microservice application context without Nacos or RocketMQ running.
 *
 * <p>This is the guard that catches framework-upgrade breakage: a missing autoconfiguration class
 * or an ambiguous bean shows up here as a failing build rather than as a service that will not boot
 * in the environment.
 *
 * @author zhuling
 */
@SpringBootTest(
    classes = {
      BootcampFrameworkMicroServiceApplication.class,
      MicroserviceApplicationContextTest.RocketMqTestConfiguration.class
    },
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {
      "spring.cloud.nacos.discovery.enabled=false",
      "spring.cloud.nacos.config.enabled=false",
      "spring.cloud.service-registry.auto-registration.enabled=false",
      "spring.cloud.loadbalancer.nacos.enabled=false",
      "spring.autoconfigure.exclude=org.apache.rocketmq.spring.autoconfigure.RocketMQAutoConfiguration",
      "spring.kafka.listener.auto-startup=false",
      "spring.kafka.bootstrap-servers=127.0.0.1:1",
      "microservice.ttl=60",
      "microservice.app-key=test-app",
      "microservice.secret=test-secret"
    })
class MicroserviceApplicationContextTest {

  @Autowired ApplicationContext context;

  @Autowired ProducerCaller producerCaller;

  @Autowired CircuitBreakerFactory<?, ?> circuitBreakerFactory;

  @Value("${local.server.port}")
  int port;

  @Test
  void contextLoads() {
    assertThat(context).isNotNull();
    assertThat(context.getBeanDefinitionCount()).isPositive();
  }

  @Test
  void shutdownEndpointIsNotExposed() throws Exception {
    assertThat(context.getBeanNamesForType(ShutdownEndpoint.class)).isEmpty();
    assertThat(send("POST", "/actuator/shutdown")).isEqualTo(401);
  }

  @Test
  void onlyProbeAndScrapeActuatorEndpointsAreAnonymous() throws Exception {
    assertThat(send("GET", "/actuator/health")).isIn(200, 503);
    assertThat(send("GET", "/actuator/metrics")).isEqualTo(401);
  }

  /**
   * The Feign client's fallbackFactory is wired through Spring Cloud CircuitBreaker (Resilience4j).
   * Discovery is off here, so the producer has no instances and the call must land in the
   * fallback rather than throw.
   */
  @Test
  void producerCallerFallsBackWhenProducerIsUnavailable() {
    // ProducerCallerFallback is itself a ProducerCaller bean; make sure we hold the Feign proxy.
    assertThat(Proxy.isProxyClass(producerCaller.getClass())).isTrue();
    var response = producerCaller.list(new UserListRequestDto("trace", "token", List.of("u1")));
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody()).isEmpty();
  }

  /**
   * Resilience4j's default TimeLimiter would send any call slower than 1s to the fallback; it is
   * disabled so Feign's own timeouts govern.
   */
  @Test
  void circuitBreakerDoesNotCutSlowCallsAtOneSecond() {
    String result =
        circuitBreakerFactory
            .create("slow-call")
            .run(
                () -> {
                  try {
                    Thread.sleep(1_500);
                  } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                  }
                  return "completed";
                },
                failure -> "fallback");
    assertThat(result).isEqualTo("completed");
  }

  private int send(String method, String path) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .build();
    return HttpClient.newHttpClient()
        .send(request, HttpResponse.BodyHandlers.discarding())
        .statusCode();
  }

  @TestConfiguration
  static class RocketMqTestConfiguration {
    @Bean
    RocketMQTemplate rocketMQTemplate() {
      return Mockito.mock(RocketMQTemplate.class);
    }
  }
}
