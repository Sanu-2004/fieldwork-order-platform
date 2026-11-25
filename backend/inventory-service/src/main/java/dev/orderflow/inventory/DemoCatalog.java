package dev.orderflow.inventory;

import javax.sql.DataSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.demo-catalog", havingValue = "true")
class DemoCatalog implements ApplicationRunner {
    private final DataSource database;

    DemoCatalog(DataSource database) {
        this.database = database;
    }

    @Override
    public void run(ApplicationArguments args) {
        new ResourceDatabasePopulator(new ClassPathResource("demo/expanded-catalog.sql")).execute(database);
    }
}
