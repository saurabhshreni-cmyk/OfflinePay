package com.demo.upimesh;

import org.junit.jupiter.api.Test;
import java.sql.DriverManager;
import java.util.Properties;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class DatabaseLifetimeTest {
    @Test void configuredDatabaseSurvivesClosingItsLastConnection() throws Exception {
        var properties = new Properties();
        try (var input = getClass().getResourceAsStream("/application.properties")) {
            assertNotNull(input); properties.load(input);
        }
        String url = properties.getProperty("spring.datasource.url")
                .replace("mem:upimesh", "mem:lifetime_" + UUID.randomUUID());
        try {
            try (var connection = DriverManager.getConnection(url, "sa", "")) {
                connection.createStatement().execute("CREATE TABLE lifetime_marker (value_int INT)");
                connection.createStatement().execute("INSERT INTO lifetime_marker VALUES (42)");
            }
            // Models a pool refresh leaving no connections alive, without timing/sleep assumptions.
            try (var connection = DriverManager.getConnection(url, "sa", "");
                 var result = connection.createStatement().executeQuery("SELECT value_int FROM lifetime_marker")) {
                assertTrue(result.next()); assertEquals(42, result.getInt(1));
            }
        } finally {
            try (var connection = DriverManager.getConnection(url, "sa", "")) {
                connection.createStatement().execute("SHUTDOWN");
            }
        }
    }
}
