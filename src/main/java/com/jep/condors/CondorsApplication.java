package com.jep.condors;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.jep.condors.ai.OpenAiProperties;
import com.jep.condors.backtest.chain.ThetaDataProperties;

@SpringBootApplication(scanBasePackages = {
		"com.jep.condors",
		"com.jep.tw.shared"})
@EntityScan(basePackages={
		"com.jep.condors",
		"com.jep.tw.shared"})
@EnableJpaRepositories(basePackages={
		"com.jep.condors",
		"com.jep.tw.shared"})
@EnableScheduling
@EnableCaching
@EnableConfigurationProperties({OpenAiProperties.class, ThetaDataProperties.class})
public class CondorsApplication {

	public static void main(String[] args) {
		
		SpringApplication.run(CondorsApplication.class, args);
		
	}

}
