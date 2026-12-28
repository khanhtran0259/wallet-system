package com.project.wallet.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    public static final String TRANSFER_EVENTS_TOPIC = "transfer.events";

    @Bean
    public NewTopic transferEventsTopic() {
        return TopicBuilder.name(TRANSFER_EVENTS_TOPIC)
                .partitions(6)
                .replicas(1)
                .build();
    }
}
