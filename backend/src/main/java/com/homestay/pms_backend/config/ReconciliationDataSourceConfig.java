package com.homestay.pms_backend.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Isolated SQL execution identity exclusively for bank reconciliation finalization. */
@Configuration
@EnableConfigurationProperties(ReconciliationDataSourceProperties.class)
public class ReconciliationDataSourceConfig {

    @Bean(name = "reconciliationDataSource", destroyMethod = "close")
    @ConditionalOnProperty(prefix = "reconciliation.datasource", name = "enabled", havingValue = "true")
    public HikariDataSource reconciliationDataSource(ReconciliationDataSourceProperties properties) {
        properties.validate();
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(properties.getUrl());
        dataSource.setUsername(properties.getUsername());
        dataSource.setPassword(properties.getPassword());
        dataSource.setDriverClassName("org.postgresql.Driver");
        dataSource.setPoolName("HikariPool-pms-reconciliation");
        dataSource.setMaximumPoolSize(3);
        dataSource.setMinimumIdle(1);
        dataSource.setConnectionTimeout(10000);
        return dataSource;
    }

    @Bean(name = "reconciliationJdbcTemplate")
    @ConditionalOnProperty(prefix = "reconciliation.datasource", name = "enabled", havingValue = "true")
    public NamedParameterJdbcTemplate reconciliationJdbcTemplate(
            @Qualifier("reconciliationDataSource") HikariDataSource dataSource) {
        return new NamedParameterJdbcTemplate(dataSource);
    }
}
