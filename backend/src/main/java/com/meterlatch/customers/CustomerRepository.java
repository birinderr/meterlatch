package com.meterlatch.customers;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.meterlatch.common.Paging;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class CustomerRepository {

    private static final String SELECT = """
            SELECT c.id, c.external_id, c.display_name, c.status, c.created_at,
                   active.name AS plan_name, active.version AS plan_version
            FROM control.customers c
            LEFT JOIN LATERAL (
                SELECT p.name, v.version
                FROM control.customer_plan_assignments a
                JOIN control.plan_versions v ON v.id = a.plan_version_id
                JOIN control.plans p ON p.id = v.plan_id
                WHERE a.customer_id = c.id AND a.effective_period_start <= :periodStart
                ORDER BY a.effective_period_start DESC
                LIMIT 1
            ) active ON TRUE
            """;

    private static final String MATCHES = """
            WHERE c.project_id = :projectId
              AND (c.external_id ILIKE :pattern OR c.display_name ILIKE :pattern)
            """;

    private final JdbcClient jdbcClient;

    public CustomerRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public int count(UUID projectId) {
        return count(projectId, "");
    }

    public int count(UUID projectId, String search) {
        return jdbcClient.sql("SELECT COUNT(*) FROM control.customers c " + MATCHES)
                .param("projectId", projectId)
                .param("pattern", containsPattern(search))
                .query(Integer.class)
                .single();
    }

    /** Returns false when the external ID is taken in this project. */
    public boolean insert(UUID id, UUID projectId, String externalId, String displayName, Instant createdAt) {
        return jdbcClient.sql("""
                        INSERT INTO control.customers (id, project_id, external_id, display_name, status, created_at)
                        VALUES (:id, :projectId, :externalId, :displayName, 'ACTIVE', :createdAt)
                        ON CONFLICT (project_id, external_id) DO NOTHING
                        """)
                .param("id", id)
                .param("projectId", projectId)
                .param("externalId", externalId)
                .param("displayName", displayName)
                .param("createdAt", Timestamp.from(createdAt))
                .update() == 1;
    }

    public List<CustomerView> list(UUID projectId, String search, Instant periodStart, Paging paging) {
        return jdbcClient.sql(SELECT + MATCHES + """
                        ORDER BY c.created_at, c.id
                        LIMIT :size OFFSET :offset
                        """)
                .param("projectId", projectId)
                .param("pattern", containsPattern(search))
                .param("periodStart", Timestamp.from(periodStart))
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query(CustomerRepository::map)
                .list();
    }

    public Optional<CustomerView> find(UUID projectId, UUID customerId, Instant periodStart) {
        return jdbcClient.sql(SELECT + "WHERE c.project_id = :projectId AND c.id = :id")
                .param("projectId", projectId)
                .param("id", customerId)
                .param("periodStart", Timestamp.from(periodStart))
                .query(CustomerRepository::map)
                .optional();
    }

    /** Waits for the customer's running usage requests, and holds new ones back until commit. */
    public void lock(UUID projectId, UUID customerId) {
        jdbcClient.sql("""
                        SELECT id FROM control.customers
                        WHERE project_id = :projectId AND id = :id
                        FOR NO KEY UPDATE
                        """)
                .param("projectId", projectId)
                .param("id", customerId)
                .query(UUID.class)
                .optional();
    }

    public void update(UUID projectId, UUID customerId, String displayName, String status) {
        jdbcClient.sql("""
                        UPDATE control.customers SET display_name = :displayName, status = :status
                        WHERE project_id = :projectId AND id = :id
                        """)
                .param("displayName", displayName)
                .param("status", status)
                .param("projectId", projectId)
                .param("id", customerId)
                .update();
    }

    /** Matches the text literally: % and _ typed by the user are not wildcards. */
    private static String containsPattern(String search) {
        String literal = search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + literal + "%";
    }

    private static CustomerView map(ResultSet rs, int rowNum) throws SQLException {
        return new CustomerView(
                rs.getObject("id", UUID.class),
                rs.getString("external_id"),
                rs.getString("display_name"),
                rs.getString("status"),
                rs.getString("plan_name"),
                rs.getObject("plan_version", Integer.class),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    /** The plan fields describe this month and are null when the customer has no plan yet. */
    public record CustomerView(
            UUID id,
            String externalId,
            String displayName,
            String status,
            String currentPlanName,
            Integer currentPlanVersion,
            Instant createdAt
    ) {
        @JsonIgnore
        public boolean active() {
            return "ACTIVE".equals(status);
        }
    }
}
