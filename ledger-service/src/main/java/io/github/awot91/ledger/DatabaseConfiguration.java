package io.github.awot91.ledger;

import javax.sql.DataSource;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;
import org.springframework.jdbc.support.SQLExceptionTranslator;

@Configuration(proxyBeanMethods = false)
class DatabaseConfiguration {

    /**
     * Spring's default translator does not recognise a Postgres lock timeout (SQL state 55P03) and reports it as an
     * unknown error. This one knows Postgres's own codes, so a timeout becomes a CannotAcquireLockException and the
     * API can answer "busy, try again" instead of a 500.
     */
    @Bean
    SQLExceptionTranslator sqlExceptionTranslator(DataSource dataSource) {
        return new SQLErrorCodeSQLExceptionTranslator(dataSource);
    }
}
