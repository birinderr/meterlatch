package com.meterlatch.audit;

import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.workspace.WorkspaceAccess;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The history of changes to one project, newest first. */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/projects/{projectId}/audit")
public class AuditController {

    private final JdbcClient jdbcClient;
    private final WorkspaceAccess access;

    public AuditController(JdbcClient jdbcClient, WorkspaceAccess access) {
        this.jdbcClient = jdbcClient;
        this.access = access;
    }

    @GetMapping
    public PageResponse<AuditEntry> list(
            @AuthenticationPrincipal OperatorPrincipal operator,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Paging paging = new Paging(page, size);
        access.forReading(operator, workspaceId, projectId);
        return new PageResponse<>(entries(workspaceId, projectId, paging), page, size, count(workspaceId, projectId));
    }

    private List<AuditEntry> entries(UUID workspaceId, UUID projectId, Paging paging) {
        return jdbcClient.sql("""
                        SELECT a.id, a.action, a.summary, a.created_at, u.email
                        FROM control.audit_log a
                        LEFT JOIN control.users u ON u.id = a.actor_user_id
                        WHERE a.workspace_id = :workspaceId AND a.project_id = :projectId
                        ORDER BY a.created_at DESC, a.id
                        LIMIT :size OFFSET :offset
                        """)
                .param("workspaceId", workspaceId)
                .param("projectId", projectId)
                .param("size", paging.size())
                .param("offset", paging.offset())
                .query((rs, rowNum) -> new AuditEntry(
                        rs.getObject("id", UUID.class),
                        rs.getString("action"),
                        rs.getString("summary"),
                        rs.getString("email"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
    }

    private long count(UUID workspaceId, UUID projectId) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM control.audit_log
                        WHERE workspace_id = :workspaceId AND project_id = :projectId
                        """)
                .param("workspaceId", workspaceId)
                .param("projectId", projectId)
                .query(Long.class)
                .single();
    }

    public record AuditEntry(UUID id, String action, String summary, String actor, Instant createdAt) {
    }
}
