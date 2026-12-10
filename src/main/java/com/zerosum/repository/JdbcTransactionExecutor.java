package com.zerosum.repository;

import com.zerosum.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Executes multi-statement JDBC work inside an explicit ACID database transaction.
 * Demonstrates manual setAutoCommit(false), commit(), and rollback() with pooled connections.
 */
@Component
public class JdbcTransactionExecutor {

    @FunctionalInterface
    public interface ConnectionWork<T> {
        T apply(Connection connection) throws SQLException;
    }

    private final DataSource dataSource;

    public JdbcTransactionExecutor(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public <T> T execute(ConnectionWork<T> work) {
        return executeInternal(work, false);
    }

    public <T> T executeReadOnly(ConnectionWork<T> work) {
        return executeInternal(work, true);
    }

    private <T> T executeInternal(ConnectionWork<T> work, boolean readOnly) {
        try (Connection conn = dataSource.getConnection()) {
            boolean originalAutoCommit = conn.getAutoCommit();
            boolean originalReadOnly = conn.isReadOnly();
            conn.setReadOnly(readOnly);
            conn.setAutoCommit(false);
            try {
                T result = work.apply(conn);
                conn.commit();
                return result;
            } catch (Exception ex) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    ex.addSuppressed(rollbackEx);
                }
                if (ex instanceof RuntimeException runtimeEx) {
                    throw runtimeEx;
                }
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Transaction rolled back: " + ex.getMessage());
            } finally {
                try {
                    conn.setAutoCommit(originalAutoCommit);
                    conn.setReadOnly(originalReadOnly);
                } catch (SQLException ignored) {
                    // Connection is closing back to HikariCP pool
                }
            }
        } catch (SQLException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Database connection failed: " + ex.getMessage());
        }
    }
}
