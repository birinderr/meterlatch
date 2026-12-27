package com.meterlatch.workspace;

import com.meterlatch.audit.AuditLog;
import com.meterlatch.common.ApiException;
import com.meterlatch.common.ErrorCodes;
import com.meterlatch.common.PageResponse;
import com.meterlatch.common.Paging;
import com.meterlatch.identity.AccountProperties;
import com.meterlatch.identity.OperatorPrincipal;
import com.meterlatch.workspace.ProjectRepository.ProjectView;
import com.meterlatch.workspace.WorkspaceRepository.WorkspaceView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Service
public class WorkspaceService {

    private final AccountProperties limits;
    private final com.meterlatch.guest.WorkspaceLimits workspaceLimits;
    private final WorkspaceRepository workspaceRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAccess access;
    private final AuditLog auditLog;
    private final Clock clock;

    public WorkspaceService(
            AccountProperties limits,
            com.meterlatch.guest.WorkspaceLimits workspaceLimits,
            WorkspaceRepository workspaceRepository,
            ProjectRepository projectRepository,
            WorkspaceAccess access,
            AuditLog auditLog,
            Clock clock
    ) {
        this.limits = limits;
        this.workspaceLimits = workspaceLimits;
        this.workspaceRepository = workspaceRepository;
        this.projectRepository = projectRepository;
        this.access = access;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    /** Not paged: the per-user cap keeps the list short. */
    public List<WorkspaceView> list(OperatorPrincipal operator) {
        return workspaceRepository.findForUser(operator.userId(), clock.instant());
    }

    @Transactional
    public WorkspaceView create(OperatorPrincipal operator, String name) {
        if (workspaceLimits.guestUser(operator.userId())) {
            throw ApiException.conflict(ErrorCodes.LIMIT_REACHED, "A guest visit cannot create another workspace");
        }
        if (workspaceRepository.lockUserAndCountOwned(operator.userId()) >= limits.maxWorkspacesPerUser()) {
            throw limitReached("workspaces", limits.maxWorkspacesPerUser());
        }
        UUID id = UUID.randomUUID();
        workspaceRepository.insertOwned(id, name.trim(), operator.userId(), clock.instant());
        auditLog.record(id, null, operator.userId(), "WORKSPACE_CREATED", id, name.trim());
        return access.requireMember(operator, id);
    }

    @Transactional
    public WorkspaceView rename(OperatorPrincipal operator, UUID workspaceId, String name) {
        access.requireOwner(operator, workspaceId);
        workspaceRepository.rename(workspaceId, name.trim());
        auditLog.record(workspaceId, null, operator.userId(), "WORKSPACE_RENAMED", workspaceId, name.trim());
        return access.requireMember(operator, workspaceId);
    }

    public PageResponse<ProjectView> listProjects(OperatorPrincipal operator, UUID workspaceId, Paging paging) {
        access.requireMember(operator, workspaceId);
        return new PageResponse<>(
                projectRepository.list(workspaceId, paging),
                paging.page(),
                paging.size(),
                projectRepository.count(workspaceId)
        );
    }

    @Transactional
    public ProjectView createProject(OperatorPrincipal operator, UUID workspaceId, String slug, String name) {
        access.requireOwner(operator, workspaceId);
        workspaceRepository.lock(workspaceId);
        if (projectRepository.count(workspaceId) >= workspaceLimits.maxProjects(workspaceId)) {
            throw limitReached("projects", workspaceLimits.maxProjects(workspaceId));
        }
        UUID id = UUID.randomUUID();
        if (!projectRepository.insert(id, workspaceId, slug, name.trim(), clock.instant())) {
            throw ApiException.conflict(ErrorCodes.ALREADY_EXISTS, "A project with this short name already exists");
        }
        auditLog.record(workspaceId, id, operator.userId(), "PROJECT_CREATED", id, slug);
        return projectRepository.find(workspaceId, id).orElseThrow();
    }

    public ProjectView getProject(OperatorPrincipal operator, UUID workspaceId, UUID projectId) {
        access.requireMember(operator, workspaceId);
        return projectRepository.find(workspaceId, projectId)
                .orElseThrow(() -> ApiException.notFound("Project was not found"));
    }

    /** Also works on an archived project, so archiving can be undone. */
    @Transactional
    public ProjectView updateProject(
            OperatorPrincipal operator,
            UUID workspaceId,
            UUID projectId,
            String name,
            Boolean archived
    ) {
        access.requireOwner(operator, workspaceId);
        ProjectView current = projectRepository.lock(workspaceId, projectId)
                .orElseThrow(() -> ApiException.notFound("Project was not found"));
        String nextName = name == null ? current.name() : name.trim();
        String nextStatus = archived == null ? current.status() : (archived ? "ARCHIVED" : "ACTIVE");
        projectRepository.update(projectId, nextName, nextStatus);
        auditLog.record(workspaceId, projectId, operator.userId(), "PROJECT_UPDATED", projectId,
                nextName + ", " + nextStatus);
        return projectRepository.find(workspaceId, projectId).orElseThrow();
    }

    private static ApiException limitReached(String what, int max) {
        return ApiException.conflict(ErrorCodes.LIMIT_REACHED, "You can have at most " + max + " " + what);
    }
}
