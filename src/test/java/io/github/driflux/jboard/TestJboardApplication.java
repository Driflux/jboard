package io.github.driflux.jboard;

import org.springframework.boot.SpringApplication;

public class TestJboardApplication {

	public static void main(String[] args) {
		SpringApplication.from(JboardApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
