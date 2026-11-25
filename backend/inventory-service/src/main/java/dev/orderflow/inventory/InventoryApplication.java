package dev.orderflow.inventory;

import dev.orderflow.common.http.RestErrors;
import dev.orderflow.common.security.ServletSecurity;
import dev.orderflow.common.event.EventConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({RestErrors.class, ServletSecurity.class, EventConfiguration.class})
public class InventoryApplication {
    public static void main(String[] args) {
        SpringApplication.run(InventoryApplication.class, args);
    }
}
