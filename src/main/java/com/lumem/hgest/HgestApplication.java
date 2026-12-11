package com.lumem.hgest;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Map;

@SpringBootApplication
public class HgestApplication {

	public static void main(String[] args) {
		SpringApplication app = new SpringApplication(HgestApplication.class);

		app.setDefaultProperties(Map.of(
				"spring.servlet.multipart.max-file-size", "10MB",
				"spring.servlet.multipart.max-request-size", "11MB"
		));

		app.run(args);
	}

}
