package com.muletrace.config;

import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class TrafficConfig {

    /** Runs after Tomcat has worked out the visitor's address behind a proxy, which Spring adds first. */
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> trafficLimit() {
        return factory -> factory.addEngineValves(new TrafficLimit());
    }
}
