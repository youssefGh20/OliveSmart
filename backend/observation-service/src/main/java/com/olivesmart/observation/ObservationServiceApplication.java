package com.olivesmart.observation;

import com.olivesmart.observation.config.ObservationAuthProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(ObservationAuthProperties.class)
public class ObservationServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(ObservationServiceApplication.class, args);
	}

}
