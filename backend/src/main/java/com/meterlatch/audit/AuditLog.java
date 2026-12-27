package com.meterlatch.audit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;

/** Records who changed what, in the same transaction as the change. Never pass a secret in the summary. */
@Component
public class AuditLog {

    private static final int MAX_SUMMARY_LENGTH = 300;

    private final JdbcClient jdbcClient;
    private final Clock clock;

    public AuditLog(JdbcClient jdbcClient, Clock clock) {
        this.jdbcClient = jdbcClient;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID workspaceId, UUID projectId, UUID actorId, String action, UUID targetId, String summary) {
        String bounded = summary.length() > MAX_SUMMARY_LENGTH ? summary.substring(0, MAX_SUMMARY_LENGTH) : summary;
        jdbcClient.sql("""
                        INSERT INTO control.audit_log (
                            id, workspace_id, project_id, actor_user_id, action, target_id, summary, created_at
                        ) VALUES (
                            :id, :workspaceId, :projectId, :actorId, :action, :targetId, :summary, :createdAt
                        )
                        """)
                .param("id", UUID.randomUUID())
                .param("workspaceId", workspaceId)
                .param("projectId", projectId)
                .param("actorId", actorId)
                .param("action", action)
                .param("targetId", targetId)
                .param("summary", bounded)
                .param("createdAt", Timestamp.from(clock.instant()))
                .update();
    }
}
