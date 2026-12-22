package io.github.kkami121.review;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({Settings.class, LlmSettings.class})
public class ReviewApplication {
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--worker")) {
            ReviewEngine.main(args);
            return;
        }
        SpringApplication.run(ReviewApplication.class, args);
    }
}
