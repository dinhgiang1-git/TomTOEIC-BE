package com.tomtoeic.common;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.stereotype.Component;

/** Pick SQL once from the actual database, never from an HTTP request or a test profile flag. */
@Component
public class DatabaseDialect {
    private final boolean postgres;
    public DatabaseDialect(DataSource source) throws SQLException {
        try(var connection=source.getConnection()) {
            String product=connection.getMetaData().getDatabaseProductName();
            if(!product.equals("PostgreSQL") && !product.equals("H2")) throw new IllegalArgumentException("Unsupported database: "+product);
            postgres=product.equals("PostgreSQL");
        }
    }
    public boolean postgres() {return postgres;}
}
